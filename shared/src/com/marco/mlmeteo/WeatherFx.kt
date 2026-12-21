package com.marco.mlmeteo

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/** Stato dell'animazione della card principale. */
class FxState {
    /** Cicli dell'icona trascorsi (vedi [drawWeather]). */
    var phase by mutableFloatStateOf(0f)
    /** Intensità 0..1 (0 = fermo). */
    var amp by mutableFloatStateOf(0f)
    /** Secondi trascorsi, per lo sfondo. */
    var time by mutableFloatStateOf(7.3f)
    /** Vero quando lo sfondo è un quadro fermo. */
    var still by mutableStateOf(true)
}

/** Durata di un ciclo dell'icona (secondi), scelta perché ogni tempo abbia il suo ritmo. */
fun fxPeriod(sky: Sky): Float = when (sky) {
    Sky.CLEAR -> 5f
    Sky.PARTLY -> 4.5f
    Sky.CLOUDY -> 4f
    Sky.FOG -> 5f
    Sky.DRIZZLE -> 1.4f
    Sky.RAIN -> 1.1f
    Sky.SNOW -> 2.6f
    Sky.STORM -> 2.4f
}

/** Istante mostrato quando lo sfondo non si muove. */
private const val STILL_TIME = 7.3f

private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

/**
 * Fa girare l'animazione.
 * mode "always": parte e resta animata. "once": si anima e poi si ferma, in un numero
 * intero di cicli, così l'icona finisce esattamente nella posizione di partenza.
 * "icons": come "always" (lo sfondo resta fermo). "off": niente.
 * [trigger] fa ripartire l'animazione (apertura, cambio località, aggiornamento, tocco).
 */
@Composable
fun rememberFx(sky: Sky, mode: String, trigger: Any): FxState {
    val st = remember { FxState() }
    LaunchedEffect(sky, mode, trigger) {
        if (mode == "off") { st.phase = 0f; st.amp = 0f; st.time = STILL_TIME; st.still = true; return@LaunchedEffect }
        // un tocco (o un aggiornamento) non azzera niente: si riparte dal punto in cui si trova l'animazione,
        // così cielo, gocce e icona non scattano
        val time0 = st.time
        val amp0 = st.amp
        val phase0 = st.phase
        val period = fxPeriod(sky)
        // "una volta": circa 6 secondi, ma sempre un numero intero di cicli
        val cycles = (6f / period).roundToInt().coerceAtLeast(1)
        val total = cycles * period
        var start = -1L
        while (true) {
            val now = withFrameNanos { it }
            if (start < 0) start = now
            val t = (now - start) / 1e9f
            // "icone": lo sfondo resta un quadro fermo
            if (mode != "icons") {
                st.still = false
                // "una volta": il cielo rallenta e si ferma, senza sparire
                val brake = total - 1.5f
                st.time = time0 + if (mode != "once" || t < brake) t else {
                    val u = ((t - brake) / 1.5f).coerceAtMost(1f)
                    brake + 1.5f * (u - u * u / 2f)
                }
            }
            if (mode == "once") {
                val prog = (t / total).coerceIn(0f, 1f)
                // la velocità cresce e cala dolcemente: si parte e si arriva fermi
                st.phase = phase0 + cycles * smooth(prog)
                st.amp = maxOf(smooth(prog / 0.2f), amp0) * smooth((1f - prog) / 0.3f)
                if (prog >= 1f) { st.phase = 0f; st.amp = 0f; st.still = true; break }
            } else {
                st.phase = phase0 + t / period
                st.amp = maxOf(smooth(t / 0.8f), amp0)
            }
        }
    }
    return st
}

// ------------------------------------------------------------------ scena

/** Che cosa disegnare nel cielo della card. */
data class Scene(
    val sky: Sky, val isDay: Boolean, val precip: Double,
    val hail: Boolean = false, val hot: Boolean = false, val frost: Boolean = false, val windy: Boolean = false,
)

fun sceneOf(cur: Current): Scene {
    val sky = skyOf(cur.code)
    val dry = sky == Sky.CLEAR || sky == Sky.PARTLY || sky == Sky.CLOUDY
    return Scene(
        sky, cur.isDay, if (cur.precip.ok()) cur.precip else 0.0,
        hail = cur.code == 96 || cur.code == 99,
        hot = dry && cur.temp.ok() && cur.temp >= 35,
        frost = cur.code == 48 || ((dry || sky == Sky.FOG) && cur.temp.ok() && cur.temp <= -3),
        windy = (cur.windGusts.ok() && cur.windGusts >= 60) || (cur.windSpeed.ok() && cur.windSpeed >= 40),
    )
}

/** Colori pieni del cielo, dall'alto in basso. Abbastanza intensi da reggere il testo bianco. */
private fun skyGradient(s: Scene): List<Color> {
    fun g(a: Long, b: Long, c: Long) = listOf(Color(a), Color(b), Color(c))
    if (s.hot) return if (s.isDay) g(0xFFB4230F, 0xFFE4570F, 0xFFD98A07) else g(0xFF2A0F2E, 0xFF6E1F38, 0xFFA8432A)
    if (s.frost) return if (s.isDay) g(0xFF0E4378, 0xFF2877AC, 0xFF6BA6C4) else g(0xFF06142E, 0xFF12365F, 0xFF2E6384)
    return if (s.isDay) when (s.sky) {
        Sky.CLEAR -> g(0xFF0F5FC2, 0xFF2F8FE3, 0xFF63ABE6)
        Sky.PARTLY -> g(0xFF1C66B4, 0xFF428FD0, 0xFF74AAD6)
        Sky.CLOUDY -> g(0xFF4A5F78, 0xFF6B8097, 0xFF8597AA)
        Sky.FOG -> g(0xFF59656F, 0xFF76828C, 0xFF919BA3)
        Sky.DRIZZLE -> g(0xFF3F5873, 0xFF5A748F, 0xFF748BA1)
        Sky.RAIN -> g(0xFF24384F, 0xFF3C5570, 0xFF566F88)
        Sky.SNOW -> g(0xFF3F5C80, 0xFF6382A5, 0xFF87A2BD)
        Sky.STORM -> g(0xFF161427, 0xFF312C4C, 0xFF4D4668)
    } else when (s.sky) {
        Sky.CLEAR -> g(0xFF050B22, 0xFF11204A, 0xFF2A3C72)
        Sky.PARTLY -> g(0xFF0A1230, 0xFF1B2950, 0xFF35456F)
        Sky.CLOUDY -> g(0xFF151C30, 0xFF29334C, 0xFF404B66)
        Sky.FOG -> g(0xFF222938, 0xFF3A4354, 0xFF566070)
        Sky.DRIZZLE -> g(0xFF111A30, 0xFF222F4B, 0xFF384764)
        Sky.RAIN -> g(0xFF0B1224, 0xFF18243E, 0xFF2C3A57)
        Sky.SNOW -> g(0xFF18213C, 0xFF303E60, 0xFF50607F)
        Sky.STORM -> g(0xFF0A0815, 0xFF1B172E, 0xFF322B49)
    }
}

/**
 * Colori da usare sopra [WeatherBackdrop]: testo bianco, pannelli scuri presi dal cielo
 * e giallo sole per le icone.
 */
fun skyInk(s: Scene, base: AppColors): AppColors {
    val g = skyGradient(s)
    val deep = lerp(g[0], Color.Black, 0.45f)
    return base.copy(
        dark = true, bg = deep, card = deep.copy(alpha = 0.55f), card2 = deep,
        ink = Color.White, inkDim = Color.White.copy(alpha = 0.9f), outline = Color.White.copy(alpha = 0.3f),
        accent = Color(0xFFFFD23F), accentContainer = deep.copy(alpha = 0.6f), onAccentContainer = Color.White,
    )
}

private fun hash(i: Int, salt: Int): Float {
    var x = i * 374761393 + salt * 668265263
    x = (x xor (x ushr 13)) * 1274126177
    return ((x xor (x ushr 16)) and 0xFFFF) / 65535f
}

private fun wrap(x: Float) = x - floor(x)

private const val TAU = (2 * PI).toFloat()

/**
 * Sfondo della card: un cielo a colori pieni, nello stile della vista Cielo, con sole, luna, nuvole,
 * pioggia, grandine, fulmini, neve, nebbia, caldo, gelo e vento.
 */
@Composable
fun WeatherBackdrop(modifier: Modifier, scene: Scene, fx: FxState) {
    Canvas(modifier) { drawScene(scene, fx.time, fx.still) }
}

fun DrawScope.drawScene(s: Scene, t: Float, still: Boolean) {
    drawRect(Brush.verticalGradient(skyGradient(s), 0f, size.height))
    val clearish = s.sky == Sky.CLEAR || s.sky == Sky.PARTLY
    when {
        s.hot && s.isDay -> blazingSun(t)
        !s.isDay && (clearish || s.hot || s.frost) -> { stars(t); moon(t) }
        s.isDay && (clearish || s.frost) -> sun(t, if (s.frost) Color(0xFFFFF1C2) else Color(0xFFFFD23F))
    }
    clouds(s, t)
    when (s.sky) {
        Sky.DRIZZLE -> rain(s, t, 45, 8f, 0.8f)
        Sky.RAIN -> rain(s, t, (55 + s.precip * 5).coerceAtMost(150.0).toInt(), 17f, 1.25f)
        Sky.STORM -> {
            lightning(t, still)
            rain(s, t, if (s.hail) 55 else 110, 18f, 1.4f)
            if (s.hail) hail(t)
        }
        Sky.SNOW -> snow(s, t)
        Sky.FOG -> fog(t, s.isDay)
        else -> {}
    }
    if (s.hot) heat(t, s.isDay)
    if (s.frost) frost(t)
    if (s.windy) wind(s, t)
    // ombra leggera in basso, dietro ai pannelli
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.16f)), size.height * 0.55f, size.height))
}

private fun DrawScope.glow(center: Offset, r: Float, color: Color) {
    drawCircle(Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center, r), r, center)
}

private fun DrawScope.rays(center: Offset, r: Float, n: Int, from: Float, to: Float, t: Float, color: Color, width: Float) {
    for (i in 0 until n) {
        val a = i * TAU / n + t * 0.18f
        val dir = Offset(cos(a), sin(a))
        val end = to + 0.14f * sin(t * 2.2f + i * 1.9f)
        drawLine(color, center + dir * (r * from), center + dir * (r * end), width, StrokeCap.Round)
    }
}

/** Sole nell'angolo in alto, con raggi che girano e un alone che respira. */
private fun DrawScope.sun(t: Float, color: Color) {
    val c = Offset(size.width * 0.93f, size.height * 0.03f)
    val r = 62f * density
    glow(c, r * (4.2f + 0.25f * sin(t * 1.3f)), Color(0xFFFFE08A).copy(alpha = 0.55f))
    rays(c, r, 16, 1.25f, 1.75f, t, color.copy(alpha = 0.85f), 6f * density)
    drawCircle(Color(0xFFFFB81F), r, c)
    drawCircle(color, r * 0.84f, c)
    // riflessi dell'obiettivo
    val to = Offset(size.width * 0.12f, size.height * 0.88f)
    listOf(0.34f to 16f, 0.52f to 7f, 0.7f to 28f, 0.9f to 11f).forEachIndexed { i, (k, rad) ->
        val p = c + (to - c) * (k + 0.012f * sin(t * 0.7f + i))
        drawCircle(Color.White.copy(alpha = 0.09f), rad * density, p)
    }
}

private fun DrawScope.blazingSun(t: Float) {
    val c = Offset(size.width * 0.86f, size.height * 0.07f)
    val r = 80f * density
    glow(c, r * (5f + 0.4f * sin(t * 2f)), Color(0xFFFFD45C).copy(alpha = 0.7f))
    // anelli di calore che si allargano
    for (i in 0 until 4) {
        val p = wrap(t * 0.28f + i / 4f)
        drawCircle(Color(0xFFFFE9A8).copy(alpha = 0.42f * (1 - p)), r * (1.1f + p * 3f), c, style = Stroke((2f + 5f * (1 - p)) * density))
    }
    rays(c, r, 22, 1.18f, 1.7f, t * 1.6f, Color(0xFFFFE27A), 5f * density)
    rays(c, r, 22, 1.2f, 1.42f, -t, Color(0xFFFFB81F), 3f * density)
    drawCircle(Color(0xFFFFC21F), r, c)
    drawCircle(Color(0xFFFFE566), r * 0.82f, c)
    drawCircle(Color(0xFFFFF8D6), r * 0.52f * (1f + 0.05f * sin(t * 3f)), c)
}

private fun DrawScope.stars(t: Float) {
    for (i in 0 until 70) {
        val p = Offset(hash(i, 1) * size.width, hash(i, 2) * size.height * 0.85f)
        val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * (1.2f + hash(i, 3) * 2.2f) + i))
        val r = (0.6f + hash(i, 4) * 1.3f) * density
        drawCircle(Color.White.copy(alpha = 0.9f * tw), r, p)
        if (i % 11 == 0) {
            val l = r * 4.5f * tw
            drawLine(Color.White.copy(alpha = 0.7f * tw), p - Offset(l, 0f), p + Offset(l, 0f), 0.9f * density, StrokeCap.Round)
            drawLine(Color.White.copy(alpha = 0.7f * tw), p - Offset(0f, l), p + Offset(0f, l), 0.9f * density, StrokeCap.Round)
        }
    }
    // stella cadente
    val p = wrap(t / 6.5f + 0.35f)
    if (p < 0.12f) {
        val k = p / 0.12f
        val head = Offset(size.width * (0.75f - 0.45f * k), size.height * (0.06f + 0.22f * k))
        val tail = head + Offset(size.width * 0.14f, -size.height * 0.068f)
        drawLine(Brush.linearGradient(listOf(Color.White.copy(alpha = sin(k * PI.toFloat())), Color.Transparent), head, tail), head, tail, 2.2f * density, StrokeCap.Round)
    }
}

private fun DrawScope.moon(t: Float) {
    val c = Offset(size.width * 0.80f, size.height * 0.235f)
    val r = 26f * density
    glow(c, r * (3.6f + 0.15f * sin(t)), Color(0xFFF3ECC8).copy(alpha = 0.32f))
    val disc = Path().apply { addOval(Rect(c, r)) }
    val shadow = Path().apply { addOval(Rect(c + Offset(-r * 0.62f, -r * 0.28f), r * 0.95f)) }
    drawPath(Path().apply { op(disc, shadow, PathOperation.Difference) }, Color(0xFFF6EFCB))
}

/** Nuvola paffuta come nella vista Cielo, con la pancia in ombra. */
private fun DrawScope.puff(cx: Float, cy: Float, w: Float, top: Color, bottom: Color) {
    val h = w * 0.34f
    val path = Path().apply {
        addRoundRect(RoundRect(Rect(cx - w / 2, cy, cx + w / 2, cy + h), CornerRadius(h / 2)))
        addOval(Rect(Offset(cx - w * 0.12f, cy + h * 0.12f), w * 0.24f))
        addOval(Rect(Offset(cx + w * 0.18f, cy + h * 0.22f), w * 0.17f))
    }
    drawPath(path, Brush.verticalGradient(listOf(top, bottom), cy - w * 0.12f, cy + h))
}

private fun DrawScope.clouds(s: Scene, t: Float) {
    val n = when {
        s.hot || s.frost -> 0
        s.sky == Sky.CLEAR -> if (s.windy) 4 else 0
        s.sky == Sky.PARTLY -> 5
        s.sky == Sky.FOG -> 0
        else -> 9
    }
    val (top, bottom) = when {
        s.sky == Sky.STORM -> Color(0xFF6A6488) to Color(0xFF2A2643)
        !s.isDay -> Color(0xFF76839F) to Color(0xFF3A4563)
        s.sky == Sky.RAIN -> Color(0xFF9DAEC1) to Color(0xFF50667F)
        s.sky == Sky.CLOUDY || s.sky == Sky.DRIZZLE -> Color(0xFFE3EAF2) to Color(0xFF8D9FB3)
        else -> Color.White to Color(0xFFCFE0F0)
    }
    val heavy = s.sky != Sky.PARTLY && s.sky != Sky.CLEAR
    // dal fondo (piccole, lente, trasparenti) al primo piano
    for (i in 0 until n) {
        val depth = (i + 1f) / n
        val w = (70f + 90f * depth + hash(i, 6) * 40f) * density * if (heavy) 1.2f else 1f
        val speed = (5f + 16f * depth) * density * if (s.windy) 7f else 1f
        val span = size.width + w * 1.6f
        // sparse in modo regolare, così il cielo non resta vuoto da un lato
        val x = (((i * (if (n % 2 == 0) 3 else 4) % n) + hash(i, 7) * 0.7f) / n * span + t * speed) % span - w * 0.8f
        val y = if (heavy) -w * 0.12f + hash(i, 8) * size.height * 0.27f
            else size.height * (0.04f + hash(i, 8) * 0.52f) + sin(t * 0.5f + i) * 3f * density
        val a = if (heavy) 0.5f + 0.4f * depth else 0.18f + 0.30f * depth
        puff(x, y, w, top.copy(alpha = a), bottom.copy(alpha = a * 0.85f))
    }
}

/** Pioggia su due piani, con gli schizzi in fondo. */
private fun DrawScope.rain(s: Scene, t: Float, n: Int, lenDp: Float, speed: Float) {
    val w = size.width; val h = size.height
    val slant = if (s.windy) 0.55f else 0.2f
    val col = Color(0xFFD6EBFF)
    for (i in 0 until n) {
        val near = i % 3 == 0
        val len = lenDp * density * if (near) 1.45f else 0.85f
        val v = speed * (if (near) 1.25f else 0.85f) * (0.85f + hash(i, 11) * 0.3f)
        val y = wrap(hash(i, 10) + t * v) * (h + len) - len
        val x = hash(i, 9) * w * (1f + slant * 2) - y * slant
        drawLine(col.copy(alpha = if (near) 0.75f else 0.36f), Offset(x, y), Offset(x - len * slant, y + len),
            (if (near) 2.1f else 1.1f) * density, StrokeCap.Round)
    }
    if (s.sky == Sky.DRIZZLE) return
    for (i in 0 until n / 5) {
        val p = wrap(t * 1.9f + hash(i, 19))
        val c = Offset(hash(i, 20) * w, h - (4f + hash(i, 21) * 14f) * density)
        val rx = (2f + 9f * p) * density
        drawOval(col.copy(alpha = 0.6f * (1 - p)), c - Offset(rx, rx * 0.3f), Size(rx * 2, rx * 0.6f), style = Stroke(1.2f * density))
    }
}

private fun DrawScope.stone(p: Offset, r: Float, alpha: Float) {
    drawCircle(Color(0xFFB9DBF5).copy(alpha = alpha), r, p)
    drawCircle(Color.White.copy(alpha = alpha), r * 0.66f, p - Offset(r * 0.18f, r * 0.2f))
}

/** Chicchi di grandine che cadono veloci, rimbalzano e si ammucchiano. */
private fun DrawScope.hail(t: Float) {
    val w = size.width; val h = size.height
    val floorY = h - 9f * density
    for (i in 0 until 46) {
        val r = (2.4f + hash(i, 30) * 3.4f) * density
        val cycle = t * (0.85f + hash(i, 31) * 0.5f) + hash(i, 32)
        val p = wrap(cycle)
        val k = floor(cycle).toInt()
        val x0 = hash(i * 97 + k, 33) * w
        val ground = floorY - hash(i, 34) * 12f * density
        if (p < 0.68f) {
            val q = p / 0.68f
            val pos = Offset(x0 - q * 26f * density, -r + (ground + r) * (0.45f * q + 0.55f * q * q))
            drawLine(Color.White.copy(alpha = 0.28f), pos - Offset(-r * 1.2f, r * 5f), pos, r * 0.9f, StrokeCap.Round)
            stone(pos, r, 0.97f)
        } else {
            // due rimbalzi, il secondo più basso
            val q = (p - 0.68f) / 0.32f
            val first = q < 0.65f
            val u = if (first) q / 0.65f else (q - 0.65f) / 0.35f
            val up = (if (first) 46f else 14f) * (0.5f + hash(i, 35)) * density * 4f * u * (1 - u)
            val dir = if (hash(i * 97 + k, 36) < 0.5f) -1f else 1f
            stone(Offset(x0 - 26f * density + dir * q * 30f * density, ground - up), r * 0.9f, 1f - q * 0.45f)
        }
    }
    for (i in 0 until 90) {
        stone(Offset(hash(i, 37) * w, h - hash(i, 38) * 8f * density), (1.8f + hash(i, 39) * 2.6f) * density, 0.9f)
    }
}

private fun DrawScope.boltPath(from: Offset, to: Offset, seed: Int, steps: Int, jitter: Float): List<Offset> =
    (0..steps).map { i ->
        val k = i.toFloat() / steps
        val off = if (i == 0 || i == steps) 0f else (hash(seed + i * 13, 40) - 0.5f) * 2f * jitter
        from + (to - from) * k + Offset(off, 0f)
    }

private fun DrawScope.strokeBolt(pts: List<Offset>, a: Float, scale: Float) {
    val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
    drawPath(path, Color(0xFFB9A4FF).copy(alpha = 0.22f * a), style = Stroke(15f * density * scale, cap = StrokeCap.Round))
    drawPath(path, Color(0xFFD9CCFF).copy(alpha = 0.55f * a), style = Stroke(6.5f * density * scale, cap = StrokeCap.Round))
    drawPath(path, Color.White.copy(alpha = a), style = Stroke(2.4f * density * scale, cap = StrokeCap.Round))
}

/** Saette ramificate, ogni volta in un punto diverso, con il lampo che accende il cielo. */
private fun DrawScope.lightning(t: Float, still: Boolean) {
    val cycle = 2.7f
    // il primo lampo arriva quasi subito
    val u = (t + cycle - 0.4f) / cycle
    val k = floor(u).toInt()
    val f = (u - k) * cycle
    val a = when {
        still -> 0.85f
        f < 0.09f -> 1f
        f < 0.15f -> 0.2f
        f < 0.27f -> 0.95f
        f < 0.6f -> (0.6f - f) / 0.33f * 0.7f
        else -> 0f
    }
    if (a <= 0f) return
    val seed = if (still) 5 else k * 131 + 7
    val w = size.width; val h = size.height
    val start = Offset(w * (0.38f + hash(seed, 41) * 0.52f), h * 0.06f)
    val end = Offset(start.x + (hash(seed, 42) - 0.5f) * w * 0.36f, h * (0.55f + hash(seed, 43) * 0.28f))
    if (!still) drawRect(Color(0xFFCFC3FF).copy(alpha = 0.24f * a))
    glow(start, w * 0.45f, Color(0xFFC9B8FF).copy(alpha = 0.45f * a))
    val main = boltPath(start, end, seed, 11, 17f * density)
    strokeBolt(main, a, 1f)
    listOf(3, 6).forEachIndexed { n, at ->
        val from = main[at]
        val side = if ((n + k) % 2 == 0) 1f else -1f
        val to = from + Offset(side * w * (0.12f + hash(seed + n, 44) * 0.12f), h * (0.10f + hash(seed + n, 45) * 0.08f))
        strokeBolt(boltPath(from, to, seed + 500 + n, 6, 9f * density), a * 0.85f, 0.55f)
    }
}

/** Cristallo di neve a sei punte. */
private fun DrawScope.flake(c: Offset, r: Float, angle: Float, color: Color) {
    for (i in 0 until 6) {
        val a = angle + i * TAU / 6
        val dir = Offset(cos(a), sin(a))
        drawLine(color, c, c + dir * r, r * 0.17f, StrokeCap.Round)
        val mid = c + dir * (r * 0.55f)
        for (side in listOf(-0.8f, 0.8f)) {
            drawLine(color, mid, mid + Offset(cos(a + side), sin(a + side)) * (r * 0.34f), r * 0.12f, StrokeCap.Round)
        }
    }
}

private fun DrawScope.bank(base: Float, amp: Float, phase: Float, color: Color) {
    val w = size.width
    val path = Path().apply {
        moveTo(0f, size.height)
        for (i in 0..24) {
            val x = w * i / 24f
            lineTo(x, base + sin(i * 0.45f + phase) * amp + sin(i * 0.9f + phase * 2) * amp * 0.35f)
        }
        lineTo(w, size.height); close()
    }
    drawPath(path, color)
}

/** Neve a tre profondità: puntini lontani, fiocchi e grandi cristalli che ruotano; sotto si accumula. */
private fun DrawScope.snow(s: Scene, t: Float) {
    val w = size.width; val h = size.height
    val extra = (s.precip * 12).coerceAtMost(70.0).toInt()
    val push = if (s.windy) 0.55f else 0.04f
    fun at(i: Int, v: Float, sway: Float, r: Float): Offset {
        val y = wrap(hash(i, 15) + t * v) * (h + r * 2) - r
        val x = wrap(hash(i, 16) + t * push * (0.7f + hash(i, 17) * 0.6f)) * (w + 40f * density) - 20f * density
        return Offset(x + sin(t * (0.7f + hash(i, 18)) + i) * sway * density, y)
    }
    for (i in 0 until 60 + extra) drawCircle(Color.White.copy(alpha = 0.55f), (0.9f + hash(i, 13)) * density, at(i, 0.06f + hash(i, 14) * 0.04f, 6f, 3f))
    for (i in 200 until 235 + extra / 2) drawCircle(Color.White.copy(alpha = 0.92f), (2f + hash(i, 13) * 1.8f) * density, at(i, 0.11f + hash(i, 14) * 0.06f, 12f, 8f))
    for (i in 400 until 412) {
        val r = (6f + hash(i, 13) * 6f) * density
        flake(at(i, 0.10f + hash(i, 14) * 0.07f, 18f, r), r, t * (hash(i, 19) - 0.5f) * 2f, Color.White.copy(alpha = 0.9f))
    }
    bank(h - 20f * density, 6f * density, 1.3f, Color.White.copy(alpha = 0.45f))
    bank(h - 10f * density, 4f * density, 4.1f, Color.White.copy(alpha = 0.85f))
}

private fun DrawScope.fog(t: Float, isDay: Boolean) {
    val w = size.width; val h = size.height
    val col = if (isDay) Color(0xFFE6EBEF) else Color(0xFF9AA4B8)
    // colline che spuntano appena
    bank(h * 0.80f, h * 0.045f, 0.6f, Color.Black.copy(alpha = 0.13f))
    bank(h * 0.89f, h * 0.030f, 2.9f, Color.Black.copy(alpha = 0.15f))
    for (i in 0 until 9) {
        val bw = w * (0.8f + hash(i, 50) * 0.7f)
        val bh = (22f + hash(i, 51) * 34f) * density
        val span = w + bw
        val dir = if (i % 2 == 0) 1f else -1f
        val x = wrap(hash(i, 52) + dir * t * (0.018f + hash(i, 53) * 0.03f)) * span - bw
        val y = h * (0.08f + i * 0.105f) + sin(t * 0.4f + i) * 6f * density
        val a = if (i < 4) 0.30f else 0.46f
        withTransform({ translate(x, y); scale(bw / (bh * 2), 0.5f, Offset.Zero) }) {
            glow(Offset(bh, bh), bh, col.copy(alpha = a))
        }
    }
}

/** Aria che tremola e sale dal terreno rovente. */
private fun DrawScope.heat(t: Float, isDay: Boolean) {
    val w = size.width; val h = size.height
    for (i in 0 until 11) {
        val p = wrap(t * 0.11f + i / 11f)
        val y = h * (1.02f - 0.72f * p)
        val a = sin(p * PI.toFloat()) * if (isDay) 0.30f else 0.18f
        val path = Path().apply {
            for (j in 0..40) {
                val x = w * j / 40f
                val yy = y + sin(j * 0.62f + t * 4.2f + i * 2f) * (3f + 5f * (1 - p)) * density
                if (j == 0) moveTo(x, yy) else lineTo(x, yy)
            }
        }
        drawPath(path, Color(0xFFFFF0C0).copy(alpha = a), style = Stroke((1.5f + 3f * (1 - p)) * density, cap = StrokeCap.Round))
    }
    // scintille di polvere che salgono
    for (i in 0 until 30) {
        val p = wrap(t * (0.07f + hash(i, 55) * 0.08f) + hash(i, 56))
        val x = hash(i, 57) * w + sin(t * 1.5f + i) * 9f * density
        drawCircle(Color(0xFFFFE9A0).copy(alpha = 0.75f * (1 - p)), (1f + hash(i, 58) * 1.8f) * density, Offset(x, h * (1f - p * 0.9f)))
    }
    glow(Offset(w / 2, h * 1.08f), w * 0.75f, Color(0xFFFFD04A).copy(alpha = if (isDay) 0.45f + 0.08f * sin(t * 2f) else 0.2f))
}

/** Ramo di brina che cresce: asta con rametti sempre più corti. */
private fun DrawScope.fern(from: Offset, angle: Float, len: Float, depth: Int, grow: Float, alpha: Float) {
    if (grow <= 0f) return
    val tip = from + Offset(cos(angle), sin(angle)) * (len * grow.coerceAtMost(1f))
    val col = Color(0xFFEAF8FF).copy(alpha = alpha)
    drawLine(col, from, tip, (0.5f + depth * 0.7f) * density, StrokeCap.Round)
    if (depth == 0) return
    for (i in 1..4) {
        val k = i / 5f
        val g = (grow - k) * 2.2f
        if (g <= 0f) continue
        val p = from + Offset(cos(angle), sin(angle)) * (len * k)
        val l = len * 0.36f * (1 - k * 0.6f)
        fern(p, angle - 1.0f, l, depth - 1, g, alpha * 0.9f)
        fern(p, angle + 1.0f, l, depth - 1, g, alpha * 0.9f)
    }
}

/** Brina che avanza dagli angoli, bordi ghiacciati e polvere di diamante. */
private fun DrawScope.frost(t: Float) {
    val w = size.width; val h = size.height
    val grow = smooth(0.35f + t / 4.5f)
    val ice = Color(0xFFE4F6FF)
    val corners = listOf(Offset(0f, 0f) to 0.785f, Offset(w, 0f) to 2.356f, Offset(0f, h) to -0.785f, Offset(w, h) to -2.356f)
    corners.forEachIndexed { c, (p, a) ->
        glow(p, w * 0.42f * (0.6f + 0.4f * grow), ice.copy(alpha = 0.55f))
        for (i in -2..2) {
            val len = w * (0.30f - abs(i) * 0.045f) * (0.85f + hash(c * 7 + i + 3, 60) * 0.3f)
            fern(p, a + i * 0.34f, len, 2, grow, 0.62f)
        }
    }
    // striscia di ghiaccio sul bordo basso
    bank(h - 8f * density, 3f * density, 2.2f, ice.copy(alpha = 0.7f))
    for (i in 0 until 38) {
        val y = wrap(hash(i, 61) + t * (0.015f + hash(i, 62) * 0.025f)) * h
        val x = hash(i, 63) * w + sin(t * 0.6f + i) * 8f * density
        val tw = (0.5f + 0.5f * sin(t * (2f + hash(i, 64) * 3f) + i * 2.1f))
        val r = (1.5f + hash(i, 65) * 4f) * density * tw
        val col = Color.White.copy(alpha = 0.9f * tw)
        drawLine(col, Offset(x - r, y), Offset(x + r, y), 1.1f * density, StrokeCap.Round)
        drawLine(col, Offset(x, y - r), Offset(x, y + r), 1.1f * density, StrokeCap.Round)
    }
    for (i in 0 until 5) {
        val r = (6f + hash(i, 66) * 5f) * density
        val y = wrap(hash(i, 67) + t * 0.035f) * (h + r * 2) - r
        flake(Offset(w * (0.1f + hash(i, 68) * 0.8f), y), r, t * 0.4f + i, Color.White.copy(alpha = 0.65f))
    }
}

/** Raffiche con i riccioli e foglie trascinate via. */
private fun DrawScope.wind(s: Scene, t: Float) {
    val w = size.width; val h = size.height
    for (i in 0 until 9) {
        val len = w * (0.32f + hash(i, 70) * 0.3f)
        val p = wrap(t * (0.32f + hash(i, 71) * 0.3f) + hash(i, 72))
        val x = -len * 1.4f + p * (w + len * 2.4f)
        val y = h * (0.06f + (i + hash(i, 73) * 0.7f) / 9.7f * 0.9f)
        val curl = (7f + hash(i, 74) * 9f) * density
        val path = Path().apply {
            moveTo(x, y)
            cubicTo(x + len * 0.35f, y + 9f * density, x + len * 0.65f, y - 9f * density, x + len, y)
            if (i % 2 == 0) {
                // ricciolo in punta
                cubicTo(x + len + curl * 1.3f, y + 1f, x + len + curl * 1.2f, y - curl * 1.7f, x + len, y - curl * 1.5f)
                cubicTo(x + len - curl * 0.7f, y - curl * 1.35f, x + len - curl * 0.5f, y - curl * 0.4f, x + len + curl * 0.15f, y - curl * 0.6f)
            }
        }
        drawPath(
            path, Brush.horizontalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.7f)), x, x + len),
            style = Stroke((1.4f + hash(i, 75) * 1.8f) * density, cap = StrokeCap.Round),
        )
    }
    // niente foglie sotto la pioggia o la neve
    if (s.sky == Sky.RAIN || s.sky == Sky.STORM || s.sky == Sky.SNOW || s.sky == Sky.DRIZZLE) return
    val colors = listOf(Color(0xFFF2A63B), Color(0xFFD9622B), Color(0xFF9CBB45), Color(0xFFE8C547))
    for (i in 0 until 16) {
        val r = (5f + hash(i, 76) * 6f) * density
        val p = wrap(t * (0.2f + hash(i, 77) * 0.22f) + hash(i, 78))
        val x = -r * 3 + p * (w + r * 6)
        val y = h * (0.1f + hash(i, 79) * 0.82f) + sin(p * TAU * (1f + hash(i, 80)) + i) * 28f * density
        val turn = (t * (140f + hash(i, 81) * 220f) + i * 47f) % 360f
        withTransform({ translate(x, y); rotate(turn, Offset.Zero); scale(1f, 0.35f + 0.65f * abs(sin(t * 3f + i)), Offset.Zero) }) {
            val leaf = Path().apply {
                moveTo(-r, 0f); quadraticTo(0f, -r * 0.95f, r, 0f); quadraticTo(0f, r * 0.95f, -r, 0f); close()
            }
            drawPath(leaf, colors[i % colors.size])
            drawLine(Color.Black.copy(alpha = 0.25f), Offset(-r * 1.4f, 0f), Offset(r * 0.7f, 0f), 0.9f * density)
        }
    }
}
