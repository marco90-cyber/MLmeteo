package com.marco.mlmeteo

import androidx.compose.ui.graphics.lerp
import kotlin.math.ln
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Indicatori animati delle schede dei dettagli (umidità, vento, pioggia, pressione, UV, aria).
 * Si riempiono quando compaiono; se le animazioni sono attive hanno un piccolo movimento continuo.
 */

/** Valore che cresce da 0 al valore vero quando la scheda compare. */
@Composable
fun rememberGrow(target: Float): Float {
    val a = remember { Animatable(0f) }
    LaunchedEffect(target) { a.animateTo(target, tween(1100, easing = FastOutSlowInEasing)) }
    return a.value
}

/** Secondi trascorsi (0 se le animazioni sono spente). */
@Composable
fun gaugeClock(): Float {
    if (AppState.settings.animations == "off") return 0f
    val tr = rememberInfiniteTransition(label = "indicatori")
    val t by tr.animateFloat(0f, 3600f, infiniteRepeatable(tween(3_600_000, easing = LinearEasing)), label = "t")
    return t
}

/** Umidità: tubo verticale che si riempie d'acqua, con l'onda in superficie. */
@Composable
fun HumidityGauge(modifier: Modifier, fraction: Float) {
    val c = LocalAppColors.current
    val f = rememberGrow(fraction.coerceIn(0f, 1f))
    val t = gaugeClock()
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val tube = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, w, h, CornerRadius(w / 2))) }
        drawPath(tube, c.outline)
        clipPath(tube) {
            val level = h * (1 - f)
            val wave = Path().apply {
                moveTo(0f, h)
                lineTo(0f, level)
                val steps = 12
                for (i in 0..steps) {
                    val x = w * i / steps
                    lineTo(x, level + sin(t * 3f + i * 0.9f) * 2.2f * density * if (f > 0.02f) 1f else 0f)
                }
                lineTo(w, h)
                close()
            }
            drawPath(wave, Brush.verticalGradient(listOf(Color(0xFF8FD3FF), Color(0xFF3D8BFF)), level, h))
        }
    }
}

/** Scala verticale (pressione, UV): binario colorato e pallino sul valore. */
@Composable
fun VerticalScale(modifier: Modifier, fraction: Float, colors: List<Color>) {
    val c = LocalAppColors.current
    val f = rememberGrow(fraction.coerceIn(0f, 1f))
    val t = gaugeClock()
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val trackW = w * 0.32f
        val x = w * 0.62f
        drawRoundRect(Brush.verticalGradient(colors.reversed().map { it.copy(alpha = 0.55f) }), Offset(x - trackW / 2, 0f), Size(trackW, h), CornerRadius(trackW / 2))
        val r = w * 0.3f
        val y = (h - r) - (h - 2 * r) * f
        val pulse = 1f + 0.08f * sin(t * 2.5f)
        val col = colors[((colors.size - 1) * f).toInt().coerceIn(0, colors.size - 1)]
        drawCircle(col.copy(alpha = 0.25f), r * 1.5f * pulse, Offset(x, y))
        drawCircle(col, r, Offset(x, y))
        drawCircle(c.card, r * 0.45f, Offset(x, y))
        // freccetta a sinistra
        val p = Path().apply { moveTo(0f, y - r * 0.6f); lineTo(r * 0.9f, y); lineTo(0f, y + r * 0.6f); close() }
        drawPath(p, col)
    }
}

/** Bussola del vento: la freccia indica dove va il vento e ondeggia un poco. */
@Composable
fun WindCompass(modifier: Modifier, dirDeg: Double, speedKmh: Double) {
    val c = LocalAppColors.current
    val t = gaugeClock()
    val appear = rememberGrow(1f)
    val tm = rememberTextMeasurer()
    Canvas(modifier) {
        val r = size.minDimension / 2
        drawCircle(c.outline, r - 1.5f * density, style = Stroke(2f * density))
        for (i in 0 until 12) {
            val a = i * PI / 6
            val len = if (i % 3 == 0) 6f else 3f
            drawLine(c.inkDim.copy(alpha = 0.6f),
                Offset(center.x + (r - 4 * density) * cos(a).toFloat(), center.y + (r - 4 * density) * sin(a).toFloat()),
                Offset(center.x + (r - (4 + len) * density) * cos(a).toFloat(), center.y + (r - (4 + len) * density) * sin(a).toFloat()),
                1.5f * density)
        }
        val n = tm.measure("N", TextStyle(color = c.inkDim, fontSize = TextSize.xs))
        drawText(n, topLeft = Offset(center.x - n.size.width / 2f, 6f * density))
        if (dirDeg.ok()) {
            val wobble = sin(t * (1.5f + (speedKmh / 40.0).toFloat().coerceAtMost(2f))) * (3f + (speedKmh / 10.0).toFloat().coerceAtMost(6f))
            rotate((dirDeg + 180).toFloat() * appear + wobble, center) {
                val tip = Offset(center.x, center.y - r * 0.62f)
                val tail = Offset(center.x, center.y + r * 0.45f)
                drawLine(Color(0xFFEF9F27), tail, tip, 3.5f * density, cap = StrokeCap.Round)
                val head = Path().apply {
                    moveTo(tip.x, tip.y - 3 * density)
                    lineTo(tip.x - 7 * density, tip.y + 9 * density)
                    lineTo(tip.x + 7 * density, tip.y + 9 * density)
                    close()
                }
                drawPath(head, Color(0xFFEF9F27))
            }
        }
    }
}

/** Fondo scala "comodo" per i mm: 2, 5, 10, 20, 50, 100. */
fun beakerMax(mm: Double): Double = listOf(2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0).firstOrNull { mm <= it * 0.92 } ?: ceil(mm / 100) * 100

/** Becher graduato: si riempie in base ai mm di pioggia; se piove, cadono gocce dentro. */
@Composable
fun RainBeaker(modifier: Modifier, mm: Double, raining: Boolean) {
    val c = LocalAppColors.current
    val max = beakerMax(mm.orZero())
    val f = rememberGrow((mm.orZero() / max).toFloat().coerceIn(0f, 1f))
    val t = gaugeClock()
    val tm = rememberTextMeasurer()
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val top = h * 0.12f; val bottom = h - 2 * density
        val l = w * 0.30f; val r = w * 0.92f
        val glass = Path().apply {
            moveTo(l - 4 * density, top - 3 * density) // beccuccio
            lineTo(l, top)
            lineTo(l, bottom - 6 * density)
            quadraticBezierTo(l, bottom, l + 6 * density, bottom)
            lineTo(r - 6 * density, bottom)
            quadraticBezierTo(r, bottom, r, bottom - 6 * density)
            lineTo(r, top)
        }
        val inner = Path().apply {
            moveTo(l, top); lineTo(l, bottom - 6 * density); quadraticBezierTo(l, bottom, l + 6 * density, bottom)
            lineTo(r - 6 * density, bottom); quadraticBezierTo(r, bottom, r, bottom - 6 * density); lineTo(r, top); close()
        }
        // acqua
        clipPath(inner) {
            val level = bottom - (bottom - top) * f
            val wave = Path().apply {
                moveTo(l, bottom)
                lineTo(l, level)
                for (i in 0..10) {
                    val x = l + (r - l) * i / 10
                    lineTo(x, level + sin(t * 3.2f + i * 0.8f) * 1.8f * density * if (f > 0.01f) 1f else 0f)
                }
                lineTo(r, bottom); close()
            }
            drawPath(wave, Brush.verticalGradient(listOf(Color(0xFF8FD3FF), Color(0xFF1E88E5)), level, bottom))
        }
        drawPath(glass, c.inkDim, style = Stroke(2f * density, cap = StrokeCap.Round))
        // tacche graduate e numeri a sinistra
        for (i in 0..4) {
            val y = bottom - (bottom - top) * i / 4f
            val long = i % 2 == 0
            drawLine(c.inkDim.copy(alpha = 0.8f), Offset(r - (if (long) 12 else 7) * density, y), Offset(r - 2 * density, y), 1.3f * density)
            if (long && i > 0) {
                val v = max * i / 4
                val txt = if (v >= 10 || v % 1.0 == 0.0) "${v.toInt()}" else String.format("%.1f", v).replace('.', ',')
                val m = tm.measure(txt, TextStyle(color = c.inkDim, fontSize = 11.sp))
                drawText(m, topLeft = Offset((l - 6 * density - m.size.width).coerceAtLeast(0f), y - m.size.height / 2f))
            }
        }
        // gocce che cadono nel becher
        if (raining && t > 0f) {
            for (k in 0 until 3) {
                val ph = ((t * 0.9f + k / 3f) % 1f)
                val x = l + (r - l) * (0.3f + 0.2f * k)
                val y = -4 * density + ph * (bottom - (bottom - top) * f + 4 * density)
                drawLine(Color(0xFF3D8BFF).copy(alpha = 1f - ph * 0.6f), Offset(x, y), Offset(x - 1 * density, y + 6 * density), 2.2f * density, cap = StrokeCap.Round)
            }
        }
    }
}

/** Barra dell'aria: dal verde al viola, con il pallino che scivola sul valore. */
@Composable
fun AqiBar(modifier: Modifier, aqi: Double) {
    val c = LocalAppColors.current
    val f = rememberGrow((aqi.orZero() / 120.0).toFloat().coerceIn(0f, 1f))
    Canvas(modifier) {
        val h = size.height
        val bh = h * 0.45f
        drawRoundRect(
            Brush.horizontalGradient(listOf(Color(0xFF4CAF50), Color(0xFFCDDC39), Color(0xFFFFC107), Color(0xFFFF7043), Color(0xFFE53935), Color(0xFF8E24AA))),
            Offset(0f, (h - bh) / 2), Size(size.width, bh), CornerRadius(bh / 2),
        )
        val x = (size.width - h) * f + h / 2
        drawCircle(c.card, h / 2, Offset(x, h / 2))
        drawCircle(c.ink, h / 2, Offset(x, h / 2), style = Stroke(2f * density))
    }
}

/** Freccia del vento: punta verso dove soffia e ondeggia un poco ([t] = secondi dell'animazione). */
@Composable
fun WindArrow(modifier: Modifier, dirDeg: Double, t: Float) {
    Canvas(modifier.rotate((dirDeg + 180).toFloat() + sin(t * 2) * 3f)) {
        val p = Path().apply {
            moveTo(size.width / 2, 0f); lineTo(size.width * 0.9f, size.height); lineTo(size.width / 2, size.height * 0.72f)
            lineTo(size.width * 0.1f, size.height); close()
        }
        drawPath(p, Color(0xFFEF9F27))
    }
}

/** La luna con la parte illuminata della fase. */
@Composable
fun MoonDrawing(m: MoonInfo, modifier: Modifier) {
    val c = LocalAppColors.current
    Canvas(modifier) {
        val r = size.minDimension / 2
        drawCircle(c.outline, r)
        // parte illuminata: semicerchio + ellisse che cresce o cala
        val waxing = m.fraction < 0.5
        val k = cos(2 * PI * m.fraction).toFloat() // 1 = nuova, -1 = piena
        val path = Path().apply {
            moveTo(center.x, center.y - r)
            // semicerchio esterno sul lato illuminato
            arcTo(Rect(center, r), -90f, if (waxing) 180f else -180f, false)
            // terminatore: ellisse di larghezza r*|k|
            val w = r * abs(k)
            arcTo(Rect(center.x - w, center.y - r, center.x + w, center.y + r), 90f, if (waxing == (k > 0)) -180f else 180f, false)
            close()
        }
        drawPath(path, Color(0xFFE9E3C8))
    }
}

/** Dove si trova il sole tra alba e tramonto (o la luna tra tramonto e alba): [progress] da 0 a 1. */
class SunPosition(val night: Boolean, val progress: Float)

fun sunPosition(rise: LocalDateTime?, set: LocalDateTime?, now: LocalDateTime): SunPosition {
    if (rise == null || set == null) return SunPosition(false, 0f)
    fun seconds(a: LocalDateTime, b: LocalDateTime) = Duration.between(a, b).seconds.toFloat()
    val day = seconds(rise, set)
    if (!now.isBefore(rise) && !now.isAfter(set)) return SunPosition(false, (seconds(rise, now) / day).coerceIn(0f, 1f))
    val night = (24 * 3600f - day).coerceAtLeast(1f)
    val since = if (now.isAfter(set)) seconds(set, now) else night - seconds(now, rise)
    return SunPosition(true, (since / night).coerceIn(0f, 1f))
}

/** Visibilità: file di colline che spariscono nella foschia quando si vede poco lontano. */
@Composable
fun VisibilityGauge(modifier: Modifier, meters: Double) {
    val c = LocalAppColors.current
    // scala logaritmica: 200 m = tutto nella nebbia, 20 km = tutto nitido
    val clear = rememberGrow(if (!meters.ok()) 0f else ((ln(meters.coerceAtLeast(1.0)) - ln(200.0)) / (ln(20_000.0) - ln(200.0))).toFloat().coerceIn(0f, 1f))
    val t = gaugeClock()
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val frame = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, w, h, CornerRadius(12 * density))) }
        clipPath(frame) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF8FC4EE), Color(0xFFDDEBF5))))
            // dalla più lontana alla più vicina: la lontana si vede solo con l'aria limpida
            for (k in 0 until 4) {
                val near = k / 3f
                val seen = ((clear - (0.75f - near * 0.75f)) * 4f + 0.12f).coerceIn(0.06f, 1f)
                val base = h * (0.38f + near * 0.42f)
                val hill = Path().apply {
                    moveTo(0f, h); lineTo(0f, base)
                    for (i in 0..12) lineTo(w * i / 12f, base - (0.5f + 0.5f * sin(i * (0.55f + k * 0.17f) + k * 2.1f)) * h * (0.20f - near * 0.08f))
                    lineTo(w, h); close()
                }
                drawPath(hill, lerp(Color(0xFFD3DDE6), lerp(Color(0xFF6E9CC4), Color(0xFF2F6B4F), near), seen))
            }
            // banchi di foschia che scorrono piano
            val haze = (1f - clear) * 0.55f
            if (haze > 0.02f) for (k in 0 until 3) {
                val y = h * (0.45f + k * 0.17f)
                val dx = sin(t * 0.5f + k * 2f) * 6 * density
                drawLine(Color.White.copy(alpha = haze), Offset(-8 * density + dx, y), Offset(w + 8 * density + dx, y), 9 * density, StrokeCap.Round)
            }
        }
        drawPath(frame, c.outline, style = Stroke(1.5f * density))
    }
}

/** Polline: un fiore, con tanti più granuli nell'aria quanto più è alto il livello. */
@Composable
fun PollenGauge(modifier: Modifier, grains: Double) {
    val g = rememberGrow(1f)
    val t = gaugeClock()
    val level = when { !grains.ok() -> 0; grains < 10 -> 2; grains < 50 -> 5; grains < 200 -> 9; else -> 14 }
    val petal = when { !grains.ok() || grains < 10 -> Color(0xFF8BC34A); grains < 50 -> Color(0xFFFFCA28); grains < 200 -> Color(0xFFFF9800); else -> Color(0xFFE53935) }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val sway = sin(t * 1.4f) * 2.5f * density
        val head = Offset(w * 0.42f + sway, h * 0.46f)
        val stem = Path().apply { moveTo(w * 0.42f, h); quadraticBezierTo(w * 0.36f, h * 0.75f, head.x, head.y) }
        drawPath(stem, Color(0xFF5E9E3E), style = Stroke(3 * density, cap = StrokeCap.Round))
        drawOval(Color(0xFF6FB04A), Offset(w * 0.42f, h * 0.76f), Size(w * 0.26f, h * 0.08f))
        val r = w * 0.13f * g
        for (k in 0 until 7) {
            val a = k * 2 * PI / 7 + t * 0.05
            drawCircle(petal, r, Offset(head.x + (cos(a) * r * 1.55f).toFloat(), head.y + (sin(a) * r * 1.55f).toFloat()))
        }
        drawCircle(Color(0xFF7A5230), r * 0.95f, head)
        // granuli portati dal vento verso destra
        for (k in 0 until level) {
            val seed = (k * 0.618f) % 1f
            val ph = (seed + t * (0.05f + 0.02f * (k % 3))) % 1f
            val x = head.x + ph * (w - head.x)
            val y = h * (0.05f + 0.62f * ((k * 0.381f + 0.2f) % 1f)) + sin(t * 1.3f + k) * 3 * density
            drawCircle(Color(0xFFE0A100).copy(alpha = 0.95f - ph * 0.5f), (1.6f + (k % 3) * 0.6f) * density, Offset(x, y))
        }
    }
}

/** Mare: onde alte quanto quelle previste (fino a 4 m) e una barchetta che ci sta sopra. */
@Composable
fun SeaGauge(modifier: Modifier, waveHeight: Double) {
    val c = LocalAppColors.current
    val f = rememberGrow((waveHeight.orZero() / 4.0).toFloat().coerceIn(0f, 1f))
    val t = gaugeClock()
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val amp = h * (0.012f + 0.13f * f)
        fun y(x: Float, k: Int) = h * (0.56f + k * 0.14f) + sin(x / w * 2 * PI.toFloat() * (1.1f + k * 0.25f) + t * (1.2f + f) + k * 1.9f) * amp
        val frame = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, w, h, CornerRadius(12 * density))) }
        clipPath(frame) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFFBFE3F5), Color(0xFFEAF6FB))))
            fun wave(k: Int, color: Color) {
                val p = Path().apply { moveTo(0f, h); for (i in 0..16) { val x = w * i / 16f; lineTo(x, y(x, k)) }; lineTo(w, h); close() }
                drawPath(p, color)
            }
            wave(0, Color(0xFF5BB4D8))
            // la barca segue l'onda e si inclina con la sua pendenza
            val bx = w * 0.5f
            val by = y(bx, 0)
            val slope = Math.toDegrees(kotlin.math.atan2((y(bx + 4 * density, 0) - y(bx - 4 * density, 0)).toDouble(), (8 * density).toDouble())).toFloat()
            rotate(slope, Offset(bx, by)) {
                val u = w * 0.13f
                drawPath(Path().apply { moveTo(bx - u * 1.4f, by - u * 0.35f); lineTo(bx + u * 1.4f, by - u * 0.35f); lineTo(bx + u * 0.9f, by + u * 0.45f); lineTo(bx - u * 0.9f, by + u * 0.45f); close() }, Color(0xFFB5542F))
                drawPath(Path().apply { moveTo(bx, by - u * 0.5f); lineTo(bx, by - u * 2.7f); lineTo(bx + u * 1.3f, by - u * 0.6f); close() }, Color.White)
            }
            wave(1, Color(0xFF2B93BD))
            wave(2, Color(0xFF14698F))
        }
        drawPath(frame, c.outline, style = Stroke(1.5f * density))
    }
}

/** Affidabilità: le curve dei modelli partono insieme e restano vicine, oppure si aprono a ventaglio. */
@Composable
fun ConfidenceGauge(modifier: Modifier, confidence: Int) {
    val c = LocalAppColors.current
    val g = rememberGrow(1f)
    val spread = when (confidence) { 2 -> 0.10f; 1 -> 0.32f; 0 -> 0.72f; else -> 0f }
    val color = when (confidence) { 2 -> Color(0xFF43A857); 1 -> Color(0xFFE0A100); 0 -> Color(0xFFD9453B); else -> c.inkDim }
    Canvas(modifier) {
        val w = size.width; val h = size.height
        val x0 = 5 * density
        val end = x0 + (w - x0 * 2) * g
        for (k in -2..2) {
            val off = k / 2f * spread * h * 0.5f * g
            val line = Path().apply {
                moveTo(x0, h / 2)
                cubicTo(x0 + (end - x0) * 0.4f, h * 0.36f, x0 + (end - x0) * 0.6f, h / 2 + off * 0.6f, end, h / 2 + off)
            }
            drawPath(line, color.copy(alpha = if (k == 0) 1f else 0.6f), style = Stroke((if (k == 0) 3f else 2f) * density, cap = StrokeCap.Round))
            drawCircle(color, (if (k == 0) 3.5f else 2.5f) * density, Offset(end, h / 2 + off))
        }
        drawCircle(c.ink, 4 * density, Offset(x0, h / 2))
    }
}

/** Una riga per la card dell'affidabilità. */
fun confidenceDetail(confidence: Int): String = when (confidence) {
    2 -> "I modelli concordano"
    1 -> "Qualche differenza"
    0 -> "I modelli non concordano"
    else -> "Solo con il Multimodello"
}
