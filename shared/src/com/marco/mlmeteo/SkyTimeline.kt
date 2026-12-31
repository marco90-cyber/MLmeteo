package com.marco.mlmeteo

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val SkyHeight = 270.dp
private val StripHeight = 104.dp
private val CellWidth = 56.dp

private fun wet(s: Sky) = s == Sky.DRIZZLE || s == Sky.RAIN || s == Sky.STORM || s == Sky.SNOW

/** Frase in cima: quando arriva la pioggia (o la neve) e i momenti più caldo e più fresco. */
private fun daySummary(hours: List<Hour>, fmt: Fmt): String {
    val next = hours.take(24)
    if (next.isEmpty()) return ""
    val i = next.indexOfFirst { wet(skyOf(it.code)) }
    val rain = if (i < 0) "Niente pioggia nelle prossime ${next.size} ore." else {
        val what = if (skyOf(next[i].code) == Sky.SNOW) "Neve" else "Pioggia"
        if (i == 0) "$what in corso." else "$what probabile dalle ${fmt.hourLabel(next[i].time)} circa."
    }
    val valid = next.filter { it.temp.ok() }
    val hot = valid.maxByOrNull { it.temp } ?: return rain
    val cold = valid.minByOrNull { it.temp } ?: return rain
    return "$rain Il momento più caldo verso le ${fmt.hourLabel(hot.time)} (${fmt.temp(hot.temp)}), " +
        "il più fresco verso le ${fmt.hourLabel(cold.time)} (${fmt.temp(cold.temp)})."
}

/**
 * Il cielo nel tempo: un panorama che si trascina a destra e sinistra. Il centro è l'ora scelta;
 * giorno, notte e meteo scorrono insieme alla striscia delle ore.
 */
@Composable
fun SkyView(f: Forecast, fmt: Fmt) {
    val c = LocalAppColors.current
    val hours = remember(f) { f.todayPast + f.hours }
    val nowIndex = f.todayPast.size.coerceAtMost(hours.lastIndex)
    val start = remember(f) {
        val d = HourlyNav.date
        if (d == null || d == f.localNow.toLocalDate()) nowIndex
        else hours.indexOfFirst { it.time.toLocalDate() == d }.let { if (it < 0) nowIndex else it }
    }
    val pos = remember(f) { Animatable(start.toFloat()) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val selected by remember(f) { derivedStateOf { pos.value.roundToInt().coerceIn(0, hours.lastIndex) } }
    val h = hours[selected]
    var playing by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var target by remember(f) { mutableIntStateOf(start) }
    fun goTo(i: Int) {
        playing = false
        job?.cancel()
        target = i.coerceIn(0, hours.lastIndex)
        job = scope.launch { pos.animateTo(target.toFloat(), spring(stiffness = 120f)); job = null }
    }
    // "play": il tempo scorre da solo, due ore al secondo
    LaunchedEffect(playing, f) {
        if (!playing) return@LaunchedEffect
        job?.cancel()
        if (pos.value >= hours.lastIndex - 0.5f) pos.snapTo(nowIndex.toFloat())
        pos.animateTo(hours.lastIndex.toFloat(), tween(((hours.lastIndex - pos.value) * 500).toInt().coerceAtLeast(1), easing = LinearEasing))
        playing = false
    }
    // orologio delle animazioni (fermo se le animazioni sono spente)
    val animate = AppState.settings.animations != "off"
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(animate) {
        if (!animate) return@LaunchedEffect
        val t0 = withFrameNanos { it }
        while (true) withFrameNanos { time = (it - t0) / 1e9f }
    }
    val measurer = rememberTextMeasurer()
    val cellPx = with(LocalDensity.current) { CellWidth.toPx() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(daySummary(f.hours, fmt), color = c.inkDim, fontSize = TextSize.s, modifier = Modifier.fillMaxWidth())
        Text(relativeDay(h.time.toLocalDate(), f.localNow.toLocalDate()).uppercase(Locale.ITALY), color = c.accent, fontSize = TextSize.s, fontWeight = FontWeight.Bold)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((if (selected == nowIndex) "Ora " else "") + fmt.time(h.time), color = c.inkDim, fontSize = TextSize.xxl)
            Gap(14)
            Text(fmt.temp(h.temp), color = c.ink, fontSize = 52.sp, fontWeight = FontWeight.ExtraBold)
        }
        val event = sunEventsIn(f.days, h.time).firstOrNull()?.let { (rise, at) -> " · ${if (rise) "Alba" else "Tramonto"} ${fmt.time(at)}" } ?: ""
        Text(conditionText(h.code, h.isDay) + event, color = c.ink, fontSize = TextSize.l, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        val details = listOf(
            if (h.feels.ok()) "percepita ${fmt.temp(h.feels)}" else "",
            if (h.wind.ok()) "${windFeel(h.wind)} ${fmt.wind(h.wind)}" else "",
            fmt.rainShort(h.precipProb, h.precip).let { if (it.isEmpty()) "" else "pioggia $it" },
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        Text(details.ifEmpty { " " }, color = c.inkDim, fontSize = TextSize.s, textAlign = TextAlign.Center, maxLines = 2)
        Box(Modifier.fillMaxWidth().height(SkyHeight + StripHeight).clip(Round.l)) {
            Canvas(
                Modifier.fillMaxSize()
                    .draggable(
                        rememberDraggableState { d ->
                            job?.cancel()
                            val to = (pos.value - d / cellPx).coerceIn(0f, hours.lastIndex.toFloat())
                            if (to.roundToInt() != selected) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            job = scope.launch { pos.snapTo(to) }
                        },
                        Orientation.Horizontal,
                        onDragStarted = { playing = false },
                        onDragStopped = { v ->
                            // lo slancio porta avanti e si ferma su un'ora precisa
                            goTo((pos.value - v / cellPx * 0.22f).roundToInt())
                        },
                    )
                    // rotellina del mouse (solo su Windows): un'ora per scatto
                    .wheelZoom { steps -> goTo((job?.let { target } ?: selected) + if (steps > 0) 1 else -1) }
                    .pointerInput(f) {
                        detectTapGestures { o -> goTo((pos.value + (o.x - size.width / 2f) / cellPx).roundToInt()) }
                    },
            ) {
                drawSkyTimeline(f, hours, nowIndex, pos.value, time, animate, fmt, measurer, c)
            }
            Box(
                Modifier.align(Alignment.TopEnd).padding(12.dp).size(46.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.92f))
                    .clickable { playing = !playing },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (playing) "Ferma" else "Fai scorrere il tempo", tint = Color(0xFF1B1D33))
            }
        }
        Button(onClick = { goTo(nowIndex) }) { Text("Torna a ora") }
        Text("Trascina il cielo: a sinistra le ore passate, a destra quelle che arrivano", color = c.inkDim, fontSize = TextSize.xs,
            textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 16.dp))
    }
}

// ------------------------------------------------------------------ disegno

private fun skyColor(h: Hour): Color {
    val s = skyOf(h.code)
    return if (h.isDay) when (s) {
        Sky.CLEAR -> Color(0xFF86C6F4); Sky.PARTLY -> Color(0xFF99CDF0); Sky.CLOUDY -> Color(0xFFB7C5D2); Sky.FOG -> Color(0xFFC3CAD1)
        Sky.DRIZZLE -> Color(0xFF93A7BB); Sky.RAIN -> Color(0xFF7A8EA5); Sky.SNOW -> Color(0xFFA9BACD); Sky.STORM -> Color(0xFF595E77)
    } else when (s) {
        Sky.CLEAR -> Color(0xFF16213E); Sky.PARTLY -> Color(0xFF212D4B); Sky.CLOUDY -> Color(0xFF2D3855); Sky.FOG -> Color(0xFF3B4559)
        Sky.DRIZZLE -> Color(0xFF263150); Sky.RAIN -> Color(0xFF202A43); Sky.SNOW -> Color(0xFF333F5E); Sky.STORM -> Color(0xFF1C1A30)
    }
}

/** Quanto si vede il sole (o la luna) attraverso il cielo. */
private fun clearness(h: Hour): Float = when (skyOf(h.code)) {
    Sky.CLEAR, Sky.PARTLY -> 1f
    Sky.CLOUDY, Sky.FOG -> 0.35f
    else -> 0.08f
}

private fun rnd(i: Int, salt: Int): Float {
    var x = i * 374761393 + salt * 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 0xFFFF) / 65535f
}

private fun wrap(x: Float) = x - floor(x)

private fun DrawScope.label(m: TextMeasurer, text: String, cx: Float, top: Float, color: Color, size: Int, weight: FontWeight = FontWeight.Medium) {
    val l = m.measure(AnnotatedString(text), TextStyle(color = color, fontSize = size.sp, fontWeight = weight), maxLines = 1, softWrap = false)
    drawText(l, topLeft = Offset(cx - l.size.width / 2f, top))
}

private fun DrawScope.drawSkyTimeline(
    f: Forecast, hours: List<Hour>, nowIndex: Int, pos: Float, t: Float, animate: Boolean,
    fmt: Fmt, m: TextMeasurer, c: AppColors,
) {
    val w = size.width
    val skyH = SkyHeight.toPx()
    val cell = CellWidth.toPx()
    fun x(i: Float) = w / 2 + (i - pos) * cell
    val lo = floor(pos - w / 2 / cell - 2).toInt().coerceIn(0, hours.lastIndex)
    val hi = ceil(pos + w / 2 / cell + 2).toInt().coerceIn(0, hours.lastIndex)

    // fondo: i colori delle ore sfumano uno nell'altro
    if (hi > lo) {
        val stops = (lo..hi).map { (it - lo).toFloat() / (hi - lo) to skyColor(hours[it]) }.toTypedArray()
        drawRect(Brush.horizontalGradient(*stops, startX = x(lo.toFloat()), endX = x(hi.toFloat())), size = Size(w, skyH))
    } else drawRect(skyColor(hours[lo]), size = Size(w, skyH))
    drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.10f), Color.Transparent, Color.White.copy(alpha = 0.10f)), 0f, skyH), size = Size(w, skyH))

    // stelle (ferme nel tempo del cielo, brillano)
    for (i in lo..hi) {
        val h = hours[i]
        if (h.isDay || clearness(h) < 0.3f) continue
        for (k in 0 until 7) {
            val sx = x(i + rnd(i * 31 + k, 1) - 0.5f)
            val sy = rnd(i * 31 + k, 2) * skyH * 0.85f
            val tw = 0.45f + 0.55f * (0.5f + 0.5f * sin(t * (1f + rnd(i * 31 + k, 3) * 2f) + k + i))
            drawCircle(Color.White.copy(alpha = 0.85f * tw * clearness(h)), (0.7f + rnd(i * 31 + k, 4) * 1.3f).dp.toPx(), Offset(sx, sy))
        }
    }

    drawSunAndMoon(f, hours, pos, t, skyH)

    // nuvole
    for (i in lo..hi) {
        val h = hours[i]
        val s = skyOf(h.code)
        val n = when (s) { Sky.CLEAR, Sky.FOG -> 0; Sky.PARTLY -> if (i % 2 == 0) 1 else 0; else -> 2 }
        for (k in 0 until n) {
            val seed = i * 7 + k
            val drift = sin(t * (0.12f + rnd(seed, 5) * 0.18f) + seed) * 18.dp.toPx()
            val cw = (58 + rnd(seed, 6) * 62).dp.toPx() * if (s == Sky.PARTLY) 0.9f else 1.15f
            val cx = x(i + rnd(seed, 7) - 0.5f) + drift
            val cy = skyH * (0.10f + rnd(seed, 8) * 0.34f + k * 0.12f)
            val col = when {
                s == Sky.STORM -> Color(0xFF39364F).copy(alpha = 0.85f)
                !h.isDay -> Color(0xFF7F8BB5).copy(alpha = 0.36f)
                s == Sky.PARTLY -> Color.White.copy(alpha = 0.95f)
                wet(s) -> Color(0xFFD5DEE8).copy(alpha = 0.62f)
                else -> Color.White.copy(alpha = 0.72f)
            }
            cloud(cx, cy, cw, col)
        }
    }

    // pioggia, neve, nebbia e lampi: solo nelle ore in cui ci sono
    for (i in lo..hi) {
        val h = hours[i]
        val s = skyOf(h.code)
        val mm = h.precip.orZero()
        val left = x(i - 0.5f)
        when (s) {
            Sky.DRIZZLE, Sky.RAIN, Sky.STORM -> {
                val n = if (s == Sky.DRIZZLE) 5 else (8 + mm * 3).toInt().coerceAtMost(18)
                val len = (if (s == Sky.DRIZZLE) 7 else 13).dp.toPx()
                for (k in 0 until n) {
                    val seed = i * 53 + k
                    val y = wrap(rnd(seed, 10) + t * (1.2f + rnd(seed, 11) * 0.6f)) * skyH
                    val rx = left + rnd(seed, 9) * cell - y / skyH * 14.dp.toPx()
                    drawLine(Color(0xFFDCEBFF).copy(alpha = 0.55f), Offset(rx, y), Offset(rx - len * 0.2f, (y + len).coerceAtMost(skyH)), 1.4.dp.toPx(), StrokeCap.Round)
                }
            }
            Sky.SNOW -> for (k in 0 until (9 + mm * 6).toInt().coerceAtMost(18)) {
                val seed = i * 53 + k
                val y = wrap(rnd(seed, 15) + t * (0.10f + rnd(seed, 14) * 0.12f)) * skyH
                val rx = left + rnd(seed, 16) * cell + sin(t * (0.8f + rnd(seed, 17)) + seed) * 8.dp.toPx()
                drawCircle(Color.White.copy(alpha = 0.85f), (1.3f + rnd(seed, 13) * 2f).dp.toPx(), Offset(rx, y))
            }
            Sky.FOG -> for (k in 0 until 6) {
                val y = skyH * (0.14f + k * 0.14f)
                val dx = sin(t * 0.3f + k * 1.7f) * 20.dp.toPx()
                drawLine(Color.White.copy(alpha = 0.22f), Offset(left + dx, y), Offset(left + cell + dx, y), 11.dp.toPx(), StrokeCap.Round)
            }
            else -> {}
        }
    }
    if (animate && skyOf(hours[pos.roundToInt().coerceIn(0, hours.lastIndex)].code) == Sky.STORM) {
        val p = wrap(t / 3.1f)
        val flash = if (p < 0.03f) 1f else if (p in 0.06f..0.09f) 0.7f else 0f
        if (flash > 0f) drawRect(Color.White.copy(alpha = 0.28f * flash), size = Size(w, skyH))
    }

    // striscia delle ore, chiara di giorno e scura di notte
    val stripH = size.height - skyH
    for (i in lo..hi) {
        val h = hours[i]
        val left = x(i - 0.5f)
        val bg = if (h.isDay) Color(0xFFDCECF8) else Color(0xFF1A2342)
        drawRect(bg, Offset(left, skyH), Size(cell + 1f, stripH))
    }
    val sel = pos.roundToInt().coerceIn(0, hours.lastIndex)
    val hourPattern = DateTimeFormatter.ofPattern(if (AppState.settings.clock24) "HH" else "h a", Locale.ITALY)
    for (i in lo..hi) {
        val h = hours[i]
        val cx = x(i.toFloat())
        val ink = if (h.isDay) Color(0xFF1B1D33) else Color.White
        val icon = 28.dp.toPx()
        val top = skyH + 8.dp.toPx()
        inset(cx - icon / 2, top, w - cx - icon / 2, size.height - top - icon) {
            drawWeather(skyOf(h.code), h.isDay, AppState.settings.iconSet, c.accent, ink, snow = snowLevel(h.code))
        }
        if (i == sel) drawRoundRect(c.accent, Offset(cx - 22.dp.toPx(), skyH + 40.dp.toPx()), Size(44.dp.toPx(), 24.dp.toPx()), CornerRadius(12.dp.toPx()))
        label(m, fmt.temp(h.temp), cx, skyH + 41.dp.toPx(), if (i == sel) c.bg else ink, 16, FontWeight.ExtraBold)
        label(m, if (i == nowIndex) "Ora" else h.time.format(hourPattern), cx, skyH + 67.dp.toPx(), ink.copy(alpha = 0.85f), 12)
        sunEventsIn(f.days, h.time).firstOrNull()?.let { (rise, at) ->
            label(m, (if (rise) "↑" else "↓") + fmt.time(at), cx, skyH + 84.dp.toPx(), Color(0xFFF08A24), 10, FontWeight.Bold)
        }
    }

    // cambio di giorno
    for (i in lo.coerceAtLeast(1)..hi) {
        val d = hours[i].time.toLocalDate()
        if (d == hours[i - 1].time.toLocalDate()) continue
        val lx = x(i - 0.5f)
        drawLine(Color.White.copy(alpha = 0.7f), Offset(lx, 0f), Offset(lx, size.height), 1.5.dp.toPx())
        val l = m.measure(AnnotatedString(relativeDay(d, f.localNow.toLocalDate())), TextStyle(color = Color(0xFF1B1D33), fontSize = TextSize.xs, fontWeight = FontWeight.Bold), maxLines = 1, softWrap = false)
        val chip = Offset(lx + 6.dp.toPx(), 66.dp.toPx())
        drawRoundRect(Color.White.copy(alpha = 0.9f), chip, Size(l.size.width + 18.dp.toPx(), l.size.height + 8.dp.toPx()), CornerRadius(14.dp.toPx()))
        drawText(l, topLeft = chip + Offset(9.dp.toPx(), 4.dp.toPx()))
    }

    // freccia sull'ora scelta
    val arrow = Path().apply {
        moveTo(w / 2 - 8.dp.toPx(), skyH - 10.dp.toPx()); lineTo(w / 2 + 8.dp.toPx(), skyH - 10.dp.toPx()); lineTo(w / 2, skyH - 1.dp.toPx()); close()
    }
    drawPath(arrow, c.accent)

    // bordi sfumati
    val fade = 30.dp.toPx()
    drawRect(Brush.horizontalGradient(listOf(c.bg.copy(alpha = 0.75f), Color.Transparent), 0f, fade), size = Size(fade, size.height))
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, c.bg.copy(alpha = 0.75f)), w - fade, w), Offset(w - fade, 0f), Size(fade, size.height))
}

private fun DrawScope.cloud(cx: Float, cy: Float, w: Float, color: Color) {
    val h = w * 0.34f
    val path = Path().apply {
        addRoundRect(androidx.compose.ui.geometry.RoundRect(Rect(cx - w / 2, cy, cx + w / 2, cy + h), CornerRadius(h / 2)))
        addOval(Rect(Offset(cx - w * 0.12f, cy + h * 0.12f), w * 0.24f))
        addOval(Rect(Offset(cx + w * 0.18f, cy + h * 0.22f), w * 0.17f))
    }
    drawPath(path, color)
}

/** Sole di giorno e luna (con la sua fase) di notte: fanno un arco da un bordo all'altro del cielo. */
private fun DrawScope.drawSunAndMoon(f: Forecast, hours: List<Hour>, pos: Float, t: Float, skyH: Float) {
    val i = floor(pos).toInt().coerceIn(0, hours.lastIndex)
    val j = (i + 1).coerceAtMost(hours.lastIndex)
    val k = (pos - i).coerceIn(0f, 1f)
    val now: LocalDateTime = hours[i].time.plusMinutes((k * 60).toLong())
    val visible = clearness(hours[i]) * (1 - k) + clearness(hours[j]) * k

    val events = f.days.flatMap { d -> listOfNotNull(d.sunrise?.let { true to it }, d.sunset?.let { false to it }) }.sortedBy { it.second }
    val before = events.lastOrNull { !it.second.isAfter(now) }
    val after = events.firstOrNull { it.second.isAfter(now) }
    val isDay: Boolean
    val p: Float
    if (before != null && after != null && before.first != after.first) {
        isDay = before.first
        p = (Duration.between(before.second, now).toMinutes().toFloat() / Duration.between(before.second, after.second).toMinutes().coerceAtLeast(1)).coerceIn(0f, 1f)
    } else {
        isDay = hours[i].isDay
        p = 0.5f
    }
    // compare e scompare dolcemente all'orizzonte
    val a = (visible * (0.15f + minOf(p, 1 - p) * 8f).coerceAtMost(1f)).coerceIn(0f, 1f)
    val center = Offset(size.width * (0.14f + 0.72f * p), skyH * (0.66f - 0.40f * sin(PI.toFloat() * p)))
    if (isDay) {
        val r = 30.dp.toPx()
        val glow = r * (2.9f + 0.2f * sin(t * 1.3f))
        drawCircle(Brush.radialGradient(listOf(Color(0xFFFFE08A).copy(alpha = 0.65f * a), Color.Transparent), center, glow), glow, center)
        for (n in 0 until 10) {
            val ang = n * PI.toFloat() / 5 + t * 0.25f
            val dir = Offset(kotlin.math.cos(ang), sin(ang))
            val len = 1.62f + 0.12f * sin(t * 2f + n)
            drawLine(Color(0xFFFFB81F).copy(alpha = a), center + dir * (r * 1.3f), center + dir * (r * len), 4.dp.toPx(), StrokeCap.Round)
        }
        drawCircle(Color(0xFFFFB81F).copy(alpha = a), r, center)
        drawCircle(Color(0xFFFFD23F).copy(alpha = a), r * 0.86f, center)
    } else {
        val r = 24.dp.toPx()
        val moon = moonInfo(now.toLocalDate())
        drawCircle(Brush.radialGradient(listOf(Color(0xFFF3ECC8).copy(alpha = 0.28f * a), Color.Transparent), center, r * 2.6f), r * 2.6f, center)
        val disc = Path().apply { addOval(Rect(center, r)) }
        drawPath(disc, lerp(Color(0xFF16213E), Color(0xFFF3ECC8), 0.16f).copy(alpha = a))
        // parte illuminata: l'ombra è un disco spostato in base alla fase
        val shift = (moon.illumination.toFloat() * 2f * r) * if (moon.fraction < 0.5) -1f else 1f
        val shadow = Path().apply { addOval(Rect(center + Offset(shift, 0f), r)) }
        val lit = Path().apply { op(disc, shadow, PathOperation.Difference) }
        drawPath(lit, Color(0xFFF3ECC8).copy(alpha = a))
    }
}
