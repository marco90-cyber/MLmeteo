package com.marco.mlmeteo

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import java.time.LocalDateTime
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Fulmini dal satellite MTG (EUMETSAT, area colpita negli ultimi minuti). [time] null = ultimo dato. */
fun lightningLayer(time: Instant?) = TileLayer(8, 0.95f) { z, x, y ->
    val world = 20037508.342789244
    val ts = 2 * world / (1 shl z)
    val minX = -world + x * ts
    val maxY = world - y * ts
    val t = time?.let { "&time=" + DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(it.epochSecond / 300 * 300)) } ?: ""
    "https://view.eumetsat.int/geoserver/wms?service=WMS&request=GetMap&version=1.3.0&layers=mtg_fd:li_afa&styles=" +
        "&crs=EPSG:3857&bbox=$minX,${maxY - ts},${minX + ts},$maxY&width=256&height=256&format=image/png&transparent=true$t"
}

// ------------------------------------------------------------------ strati della previsione

enum class MapLayer(val label: String, val unit: String) {
    RAIN("Pioggia", "mm/h"),
    TEMP("Temperatura", "°C"),
    WIND("Vento", "km/h"),
    GUST("Raffiche", "km/h"),
    CLOUD("Nuvole", "%"),
    SNOW("Neve", "cm/h"),
    LPI("Fulmini previsti", "J/kg"),
    VIS("Nebbia", "km"),
    PRESSURE("Isobare", "hPa"),
    CAPE("Instabilità (CAPE)", "J/kg"),
    T850("Temp. 850 hPa", "°C"),
    CLOUD_LOW("Nuvole basse", "%"),
    CLOUD_MID("Nuvole medie", "%"),
    CLOUD_HIGH("Nuvole alte", "%"),
    FREEZING("Zero termico", "m"),
    SNOWLINE("Quota neve", "m"),
    SNOW_DEPTH("Neve al suolo", "cm"),
    DBZ("Radar simulato", "dBZ");

    /** Distanza tra le linee di livello (0 = nessuna linea). */
    val contour: Double
        get() = when (this) {
            PRESSURE -> 4.0
            T850 -> 4.0
            else -> 0.0
        }

    val stops: List<Pair<Double, Color>>
        get() = when (this) {
            // verde sempre più scuro, poi giallo, arancione e rosso
            RAIN -> listOf(
                0.1 to Color(0x0096E68C), 0.2 to Color(0xBB96E68C), 0.5 to Color(0xD85FD565), 1.0 to Color(0xE636B64C),
                2.5 to Color(0xEE1F8C3A), 6.0 to Color(0xF2105A24), 10.0 to Color(0xF2F7EF45), 20.0 to Color(0xF2FF9A1F),
                40.0 to Color(0xF2F23A26), 70.0 to Color(0xF2B0128C),
            )
            TEMP -> listOf(
                -15.0 to Color(0xAA5E35B1), -5.0 to Color(0xAA3F51B5), 0.0 to Color(0xAA42A5F5), 10.0 to Color(0xAA66BB6A),
                20.0 to Color(0xAAFFEE58), 30.0 to Color(0xAAFF7043), 40.0 to Color(0xAAB71C1C),
            )
            WIND -> listOf(
                0.0 to Color(0x5580DEEA), 15.0 to Color(0x9966BB6A), 30.0 to Color(0xAAFFEE58), 50.0 to Color(0xBBFF7043),
                80.0 to Color(0xCCAB47BC),
            )
            GUST -> listOf(
                10.0 to Color(0x0080DEEA), 25.0 to Color(0x8866BB6A), 45.0 to Color(0xAAFFEE58), 65.0 to Color(0xBBFF7043),
                90.0 to Color(0xCCAB47BC), 120.0 to Color(0xDD6A1B9A),
            )
            CLOUD -> listOf(0.0 to Color(0x00FFFFFF), 30.0 to Color(0x33FFFFFF), 70.0 to Color(0x88E0E0E0), 100.0 to Color(0xBBF5F5F5))
            SNOW -> listOf(
                0.05 to Color(0x00E3F2FD), 0.2 to Color(0x99E3F2FD), 1.0 to Color(0xBB90CAF9), 2.0 to Color(0xCC7986CB),
                5.0 to Color(0xDDAB47BC),
            )
            LPI -> listOf(
                0.5 to Color(0x00FFEB3B), 1.0 to Color(0xAAFFEB3B), 5.0 to Color(0xCCFF9800), 15.0 to Color(0xDDF44336),
                40.0 to Color(0xEE9C27B0),
            )
            // visibilità: più è bassa, più la nebbia è fitta
            VIS -> listOf(0.0 to Color(0xEE8E8E99), 1.0 to Color(0xCCB0B0BA), 3.0 to Color(0x88D0D0D8), 8.0 to Color(0x33E8E8EE), 10.0 to Color(0x00FFFFFF))
            PRESSURE -> listOf(
                950.0 to Color(0x996A1B9A), 990.0 to Color(0x773949AB), 1005.0 to Color(0x5542A5F5), 1013.0 to Color(0x3366BB6A),
                1020.0 to Color(0x55FFEE58), 1030.0 to Color(0x77FF9800), 1045.0 to Color(0x99E53935),
            )
            CAPE -> listOf(
                100.0 to Color(0x0066BB6A), 300.0 to Color(0x8866BB6A), 800.0 to Color(0xAAFFEE58), 1500.0 to Color(0xCCFF9800),
                2500.0 to Color(0xDDE53935), 4000.0 to Color(0xEE9C27B0),
            )
            T850 -> listOf(
                -30.0 to Color(0xAA4A148C), -20.0 to Color(0xAA5E35B1), -10.0 to Color(0xAA3F51B5), 0.0 to Color(0xAA42A5F5),
                8.0 to Color(0xAA66BB6A), 16.0 to Color(0xAAFFEE58), 24.0 to Color(0xAAFF7043), 32.0 to Color(0xAAB71C1C),
            )
            CLOUD_LOW, CLOUD_MID, CLOUD_HIGH -> listOf(5.0 to Color(0x00FFFFFF), 30.0 to Color(0x44FFFFFF), 70.0 to Color(0x99E0E0E0), 100.0 to Color(0xCCF5F5F5))
            FREEZING -> listOf(
                0.0 to Color(0xBB4A148C), 500.0 to Color(0xAA3F51B5), 1000.0 to Color(0xAA42A5F5), 1500.0 to Color(0xAA26C6DA),
                2000.0 to Color(0xAA66BB6A), 2500.0 to Color(0xAAD4E157), 3000.0 to Color(0xAAFFEE58), 3500.0 to Color(0xAAFF9800),
                4500.0 to Color(0xAAE53935),
            )
            SNOWLINE -> listOf(
                -1.0 to Color(0xBB4A148C), 300.0 to Color(0xAA3F51B5), 700.0 to Color(0xAA42A5F5), 1200.0 to Color(0xAA26C6DA),
                1700.0 to Color(0xAA66BB6A), 2300.0 to Color(0xAAFFEE58), 3000.0 to Color(0xAAFF9800), 4000.0 to Color(0xAAE53935),
            )
            SNOW_DEPTH -> listOf(
                0.5 to Color(0x00E3F2FD), 2.0 to Color(0x99E3F2FD), 10.0 to Color(0xBB90CAF9), 30.0 to Color(0xCC7986CB),
                80.0 to Color(0xDDAB47BC), 200.0 to Color(0xEE6A1B9A),
            )
            DBZ -> listOf(
                10.0 to Color(0x009BE7FF), 15.0 to Color(0xAA9BE7FF), 20.0 to Color(0xCC00C8FF), 28.0 to Color(0xDD00B400),
                36.0 to Color(0xEEFFFF00), 44.0 to Color(0xEEFF9600), 52.0 to Color(0xEEFF0000), 60.0 to Color(0xEEC800FF),
            )
        }
}

/** Disegna sulla mappa un'immagine che copre l'area indicata (gradi). */
private fun DrawScope.drawRaster(project: (Double, Double) -> Offset, img: ImageBitmap, north: Double, south: Double, west: Double, east: Double, alpha: Float) {
    val tl = project(north, west)
    val br = project(south, east)
    drawImage(
        img, IntOffset.Zero, IntSize(img.width, img.height),
        IntOffset(tl.x.roundToInt(), tl.y.roundToInt()),
        IntSize((br.x - tl.x).roundToInt().coerceAtLeast(1), (br.y - tl.y).roundToInt().coerceAtLeast(1)),
        alpha = alpha,
        filterQuality = FilterQuality.Low,
    )
}

// ------------------------------------------------------------------ anteprima in Home

@Composable
fun RadarPreview(place: Place) {
    val c = LocalAppColors.current
    // anteprima con l'ultimo radar osservato della Protezione Civile
    val fake = FakeWeather.isFake(place)
    LaunchedEffect(fake) { if (!fake) DpcCache.ensure() }
    val state = remember(place.id) { MapState(place.lat, place.lon, 6.0) }
    val dpcFrames = if (fake) FakeWeather.radar() else DpcCache.frames
    val dpcImg = remember(dpcFrames) { dpcFrames?.lastOrNull { !it.forecast }?.let { DpcRadar.render(it.q) } }
    val layers = listOf(baseLayer(c.dark, AppState.settings.mapBrightness / 100f))
    TileMap(state, layers, interactive = false) { project, _ ->
        dpcImg?.let { drawRaster(project, it, DpcRadar.NORTH, DpcRadar.SOUTH, DpcRadar.WEST, DpcRadar.EAST, 1f) }
        val p = project(place.lat, place.lon)
        drawCircle(Color.White, 7.dp.toPx(), p)
        drawCircle(c.accent, 5.dp.toPx(), p)
    }
}

// ------------------------------------------------------------------ cache dei dati

/** Frame del radar della Protezione Civile (scaricati una volta, validi 5 minuti). */
object DpcCache {
    var frames by mutableStateOf<List<DpcRadar.Frame>?>(null)
    var loading by mutableStateOf(false)
    var progress by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    private var loadedAt = 0L
    suspend fun ensure(force: Boolean = false) {
        if (loading) return
        if (!force && frames != null && System.currentTimeMillis() - loadedAt < 5 * 60_000) return
        loading = true
        error = null
        try {
            frames = DpcRadar.load { done, total -> progress = "Scarico il radar $done/$total…" }
            loadedAt = System.currentTimeMillis()
        } catch (e: Exception) {
            error = e.message ?: "Radar non disponibile"
        }
        loading = false
        progress = ""
    }
}

/** Dati di un modello già pronti da disegnare. */
class HiRes(
    val run: String,
    val times: List<LocalDateTime>,
    val north: Double, val south: Double, val west: Double, val east: Double,
    val render: (Int, MapLayer) -> ImageBitmap?,
    val wind: ((Int, Double, Double) -> Pair<Float, Float>?)?,
)

fun layersFor(model: String): List<MapLayer> = when (model) {
    "multi" -> listOf(MapLayer.RAIN)
    "wrf" -> Wrf.layers
    "gfs" -> Gfs.layers
    "iconeu" -> IconEu.m.layers
    "icond2" -> IconD2.m.layers
    "ecmwf" -> Ecmwf.layers
    else -> Icon2i.layers
}

/** Il modello copre questo punto? */
fun modelCovers(model: String, lat: Double, lon: Double): Boolean = when (model) {
    "multi" -> MultiMap.contains(lat, lon)
    "wrf" -> Wrf.contains(lat, lon)
    "gfs" -> Gfs.contains(lat, lon)
    "iconeu" -> IconEu.m.contains(lat, lon)
    "icond2" -> IconD2.m.contains(lat, lon)
    "ecmwf" -> Ecmwf.contains(lat, lon)
    else -> Icon2i.contains(lat, lon)
}

suspend fun loadHiRes(model: String, layer: MapLayer, hours: Int, progress: (Int, Int) -> Unit): HiRes = when (model) {
    "multi" -> MultiMap.load(progress)
    "iconeu" -> IconEu.m.load(layer, hours, progress).toHiRes(layer)
    "icond2" -> IconD2.m.load(layer, hours.coerceAtMost(48), progress).toHiRes(layer)
    "ecmwf" -> Ecmwf.load(layer, hours, progress).toHiRes(layer)
    "gfs" -> Gfs.load(layer, hours, progress).toHiRes(layer)
    "wrf" -> Wrf.toHiRes(Wrf.load(layer, hours, progress), layer)
    else -> Icon2i.toHiRes(Icon2i.load(layer, hours.coerceAtMost(24), progress), layer)
}

/** Strati ad alta risoluzione già scaricati (validi 30 minuti). Uno solo in memoria alla volta. */
object HiResCache {
    private var key = ""
    private var at = 0L
    private var value: HiRes? = null
    fun get(model: String, layer: MapLayer, hours: Int): HiRes? =
        value?.takeIf { key == "$model|$layer|$hours" && System.currentTimeMillis() - at < 30 * 60_000 }
    fun put(model: String, layer: MapLayer, hours: Int, d: HiRes) { key = "$model|$layer|$hours"; at = System.currentTimeMillis(); value = d }
    fun clear() { value = null; key = "" }
}

private enum class RadarMode { DPC, MODEL }

val MapModels = listOf(
    "multi" to "Multimodello",
    "icon2i" to "ICON-2I 2 km",
    "wrf" to "WRF 1,5 km",
    "icond2" to "ICON-D2 2 km",
    "iconeu" to "ICON-EU 6 km",
    "ecmwf" to "ECMWF HD",
    "gfs" to "GFS HD",
)

/** Il modello salvato nelle impostazioni, o quello predefinito se non esiste più. */
fun validRadarModel(id: String): String = when {
    MapModels.any { it.first == id } -> id
    id == "icon_seamless" -> "iconeu" // nome usato dalle prime versioni
    else -> Settings().radarModel
}

/** Ore massime di previsione per modello. */
fun modelMaxHours(model: String) = when (model) {
    "multi" -> MultiMap.HOURS
    "icon2i" -> 24
    "icond2" -> 48
    else -> 72
}

// ------------------------------------------------------------------ schermata Radar

/** Scheda "Radar" (osservato) o uno strato della previsione. */
private val AllLayers: List<MapLayer> = MapLayer.entries.filter { l -> MapModels.any { l in layersFor(it.first) } }

/** Il modello scelto, se ha lo strato [layer]; altrimenti il più dettagliato che ce l'ha e copre la zona. */
private fun modelFor(layer: MapLayer, chosen: String, place: Place?): String {
    if (layer in layersFor(chosen)) return chosen
    val able = listOf("icon2i", "wrf", "icond2", "iconeu", "ecmwf", "gfs").filter { layer in layersFor(it) }
    return able.firstOrNull { place == null || modelCovers(it, place.lat, place.lon) } ?: able.first()
}

@Composable
private fun MapButton(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(
        Modifier.size(46.dp).clip(CircleShape).background(if (active) c.accentContainer else c.card.copy(alpha = 0.82f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = if (active) c.onAccentContainer else c.ink) }
}

@Composable
private fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(
        Modifier.clip(Round.m).background(if (selected) c.accentContainer else c.card2)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text, color = if (selected) c.onAccentContainer else c.ink, fontSize = TextSize.s, fontWeight = FontWeight.Medium)
    }
}

/** Scheda in basso: testo maiuscolo e riga sotto quella aperta. */
@Composable
private fun MapTab(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(Modifier.height(46.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(
            text.uppercase(Locale.ITALY), color = if (selected) c.ink else c.inkDim, fontSize = TextSize.s, maxLines = 1,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.padding(horizontal = 16.dp),
        )
        if (selected) Box(Modifier.matchParentSize()) { Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).background(c.accent)) }
    }
}

/**
 * Linea del tempo: le tacche scorrono sotto il segno fisso al centro. Si trascina o si tocca un punto.
 * Le tacche delle ore intere sono più alte e hanno l'orario.
 */
@Composable
private fun TimeRuler(times: List<LocalDateTime>, index: Int, fmt: Fmt, modifier: Modifier, onPick: (Int) -> Unit) {
    val c = LocalAppColors.current
    val haptic = LocalHapticFeedback.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val dense = times.size > 1 && java.time.Duration.between(times[0], times[1]).toMinutes() < 60
    val cell = with(density) { (if (dense) 24.dp else 58.dp).toPx() }
    val last = times.lastIndex
    // durante il trascinamento comanda il dito, altrimenti l'indice (con uno scorrimento morbido)
    var drag by remember(times) { mutableStateOf<Float?>(null) }
    val follow by animateFloatAsState(index.toFloat(), tween(220), label = "tempo")
    val pick by rememberUpdatedState(onPick)
    val current by rememberUpdatedState(index)
    fun go(i: Int) { val k = i.coerceIn(0, last); if (k != current) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); pick(k) } }
    Canvas(
        modifier.clipToBounds()
            .semantics { contentDescription = "Orario della mappa" }
            .draggable(
                rememberDraggableState { d ->
                    val p = ((drag ?: current.toFloat()) - d / cell).coerceIn(0f, last.toFloat())
                    drag = p
                    go(p.roundToInt())
                },
                Orientation.Horizontal,
                onDragStarted = { drag = current.toFloat() },
                onDragStopped = { drag = null },
            )
            .pointerInput(times, cell) { detectTapGestures { o -> go((current + (o.x - size.width / 2f) / cell).roundToInt()) } },
    ) {
        val pos = drag ?: follow
        val mid = size.width / 2
        val d = density.density
        val bottom = size.height - 4 * d
        for (i in times.indices) {
            val x = mid + (i - pos) * cell
            if (x < -60 * d || x > size.width + 60 * d) continue
            val t = times[i]
            val full = t.minute == 0
            val tall = if (full) 24 * d else 13 * d
            drawLine(if (i == index) c.accent else if (full) c.ink else c.inkDim, Offset(x, bottom - tall), Offset(x, bottom), (if (i == index) 3f else 2f) * d, StrokeCap.Round)
            if (full) {
                val l = measurer.measure(AnnotatedString(fmt.hourLabel(t)), TextStyle(color = if (i == index) c.ink else c.inkDim, fontSize = TextSize.xs))
                drawText(l, topLeft = Offset(x - l.size.width / 2f, bottom - 28 * d - l.size.height))
            }
        }
        // segno fisso del momento mostrato
        drawPath(Path().apply { moveTo(mid - 9 * d, 0f); lineTo(mid + 9 * d, 0f); lineTo(mid, 9 * d); close() }, c.accent)
    }
}

/** Colori del radar osservato, per la sua legenda. */
private val ObservedStops = listOf(
    Color(0xFF9BE7FF), Color(0xFF00C8FF), Color(0xFF0096FF), Color(0xFF00B400), Color(0xFF00E600),
    Color(0xFFFFFF00), Color(0xFFFF9600), Color(0xFFFF0000), Color(0xFFC800FF),
)

/** Legenda appoggiata sulla mappa: per la pioggia a parole, per il resto con i valori. */
@Composable
private fun MapLegend(layer: MapLayer?, modifier: Modifier) {
    val colors = if (layer == null) ObservedStops else layer.stops.map { it.second.copy(alpha = 1f) }.let { if (layer == MapLayer.RAIN) it.drop(1) else it }
    val labels = if (layer == null || layer == MapLayer.RAIN) listOf("Debole", "Moderata", "Forte", "Molto forte") else {
        val st = layer.stops
        fun num(v: Double) = if (v != 0.0 && kotlin.math.abs(v) < 1) v.toString().replace('.', ',') else "${v.roundToInt()}"
        listOf(num(st.first().first), num(st[st.size / 2].first), "${num(st.last().first)} ${layer.unit}")
    }
    Row(
        modifier.clip(Round.m).background(Brush.horizontalGradient(colors)).padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        labels.forEach {
            Text(it, color = Color.White, fontSize = TextSize.xs, fontWeight = FontWeight.Bold, maxLines = 1,
                style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.85f), blurRadius = 5f)))
        }
    }
}

@Composable
fun RadarScreen() {
    val c = LocalAppColors.current
    val s = AppState.settings
    val fmt = Fmt(s)
    val scope = rememberCoroutineScope()
    val place = currentPlace()
    // scheda aperta: null = radar osservato della Protezione Civile, altrimenti uno strato della previsione
    var tab by remember { mutableStateOf<MapLayer?>(null) }
    val mode = if (tab == null) RadarMode.DPC else RadarMode.MODEL
    val layer = tab ?: MapLayer.RAIN
    val model = modelFor(layer, s.radarModel, place)
    val state = remember { MapState(place?.lat ?: 42.0, place?.lon ?: 12.5, 6.0) }
    var playing by remember { mutableStateOf(false) }
    var phase by remember { mutableFloatStateOf(0f) }
    var showOptions by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    // --- radar Protezione Civile
    val fake = FakeWeather.isFake(place)
    LaunchedEffect(mode, fake) { if (mode == RadarMode.DPC && !fake) DpcCache.ensure() }
    val dpc = if (fake) FakeWeather.radar() else DpcCache.frames
    var dpcIndex by remember { mutableIntStateOf(-1) }
    LaunchedEffect(dpc) { dpc?.let { l -> dpcIndex = l.indexOfLast { !it.forecast }.coerceAtLeast(0) } }
    val dpcImages = remember(dpc) { LruCache<Int, ImageBitmap>(4) }
    fun dpcImage(i: Int): ImageBitmap? {
        val l = dpc ?: return null
        val f = l.getOrNull(i) ?: return null
        return dpcImages.get(i) ?: DpcRadar.render(f.q).also { dpcImages.put(i, it) }
    }

    // --- previsione
    var hd by remember { mutableStateOf<HiRes?>(null) }
    var hdIndex by remember { mutableIntStateOf(0) }
    var hdLoading by remember { mutableStateOf(false) }
    var hdProgress by remember { mutableStateOf("") }
    var hdError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(mode, model, layer, s.icon2iHours, reload) {
        if (mode != RadarMode.MODEL) return@LaunchedEffect
        val cached = HiResCache.get(model, layer, s.icon2iHours)
        if (cached != null) { hd = cached; hdIndex = hdIndex.coerceIn(0, (cached.times.size - 1).coerceAtLeast(0)); hdError = null; hdLoading = false; return@LaunchedEffect }
        hdLoading = true
        hdError = null
        hd = null
        HiResCache.clear()
        val name = MapModels.firstOrNull { it.first == model }?.second ?: model
        try {
            val d = loadHiRes(model, layer, s.icon2iHours) { done, total -> hdProgress = "Scarico $name $done/$total…" }
            HiResCache.put(model, layer, s.icon2iHours, d)
            hdIndex = 0
            hd = d
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // cambiato strato o modello: il nuovo caricamento è già partito, non è un errore
        } catch (e: Exception) {
            hdError = e.message ?: "$name non disponibile"
        }
        hdLoading = false
        hdProgress = ""
    }
    // le immagini si preparano fuori dallo schermo: quella mostrata, poi la successiva. Intanto resta la precedente
    val hdImages = remember(hd, layer) { LruCache<Int, ImageBitmap>(4) }
    val hdLast = remember(hd, layer) { arrayOfNulls<ImageBitmap>(1) }
    var hdReady by remember { mutableIntStateOf(0) }
    LaunchedEffect(hd, layer, hdIndex) {
        val d = hd ?: return@LaunchedEffect
        if (d.times.isEmpty()) return@LaunchedEffect
        for (k in listOf(hdIndex.coerceIn(0, d.times.size - 1), (hdIndex + 1) % d.times.size)) {
            if (hdImages.get(k) != null) continue
            val img = withContext(Dispatchers.Default) { try { d.render(k, layer) } catch (e: OutOfMemoryError) { null } } ?: continue
            hdImages.put(k, img)
            hdReady++
        }
    }

    // --- animazione con dissolvenza
    LaunchedEffect(playing, mode, hd, hdImages) {
        phase = 0f
        while (playing) {
            if (mode == RadarMode.MODEL) {
                // aspetta (al massimo 3 secondi) che la prossima immagine sia pronta
                val n = hd?.times?.size ?: 0
                var wait = 0
                while (n > 0 && hdImages.get((hdIndex + 1) % n) == null && wait++ < 60) delay(50)
            }
            for (k in 1..8) {
                delay(if (mode == RadarMode.MODEL) 45 else 80)
                phase = k / 8f
            }
            when (mode) {
                RadarMode.MODEL -> hd?.let { if (it.times.isNotEmpty()) hdIndex = (hdIndex + 1) % it.times.size }
                RadarMode.DPC -> (if (fake) FakeWeather.radar() else DpcCache.frames)?.let { if (it.isNotEmpty()) dpcIndex = (dpcIndex + 1) % it.size }
            }
            phase = 0f
        }
    }

    // --- fulmini (solo radar)
    val lightningTime: Instant? = when (mode) {
        RadarMode.DPC -> dpc?.getOrNull(dpcIndex)?.takeIf { !it.forecast && dpcIndex != dpc.indexOfLast { f -> !f.forecast } }
            ?.let { Instant.ofEpochMilli(it.time) }
        else -> null
    }
    val showLightning = s.showLightning && mode == RadarMode.DPC && dpc?.getOrNull(dpcIndex)?.forecast != true

    val layers = buildList {
        add(baseLayer(c.dark, s.mapBrightness / 100f))
        if (showLightning) add(lightningLayer(lightningTime))
    }

    Column(Modifier.fillMaxSize().background(c.card)) {
        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
            TileMap(state, layers, maxZoom = 11.0) { project, world ->
                when (mode) {
                    RadarMode.DPC -> {
                        val a = dpcImage(dpcIndex)
                        val nextIdx = dpc?.let { if (it.isEmpty()) -1 else (dpcIndex + 1) % it.size } ?: -1
                        val b = if (phase > 0f) dpcImage(nextIdx) else null
                        if (a != null) drawRaster(project, a, DpcRadar.NORTH, DpcRadar.SOUTH, DpcRadar.WEST, DpcRadar.EAST, if (b != null) 1f - phase else 1f)
                        if (b != null) drawRaster(project, b, DpcRadar.NORTH, DpcRadar.SOUTH, DpcRadar.WEST, DpcRadar.EAST, phase)
                    }
                    RadarMode.MODEL -> {
                        val d = hd
                        if (d != null && d.times.isNotEmpty() && hdReady >= 0) {
                            val n = d.times.size
                            val a = hdImages.get(hdIndex.coerceIn(0, n - 1))?.also { hdLast[0] = it } ?: hdLast[0]
                            val b = if (phase > 0f) hdImages.get((hdIndex + 1) % n) else null
                            if (a != null) drawRaster(project, a, d.north, d.south, d.west, d.east, if (b != null) 1f - phase else 1f)
                            if (b != null) drawRaster(project, b, d.north, d.south, d.west, d.east, phase)
                            val windFn = d.wind
                            if (windFn != null) drawWind(state, world, c.dark) { lat, lon -> windFn(hdIndex.coerceIn(0, n - 1), lat, lon) }
                        }
                    }
                }
                if (place != null) {
                    val p = project(place.lat, place.lon)
                    drawCircle(Color.Black.copy(alpha = 0.75f), 10.dp.toPx(), p)
                    drawCircle(c.accent, 7.5.dp.toPx(), p)
                }
            }

            // ---------------- in alto: indietro, opzioni, ricarica
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapButton(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") { radarBack() }
                Spacer(Modifier.weight(1f))
                MapButton(Icons.Filled.Refresh, "Ricarica") {
                    playing = false
                    Tiles.clearFailed()
                    when (mode) {
                        RadarMode.DPC -> if (!fake) scope.launch { DpcCache.ensure(force = true) }
                        RadarMode.MODEL -> { HiResCache.clear(); reload++ }
                    }
                }
                MapButton(Icons.Filled.Layers, "Modello e aspetto della mappa", active = showOptions) { showOptions = !showOptions }
            }

            // ---------------- in basso a destra: posizione, fulmini, legenda
            Column(Modifier.align(Alignment.BottomEnd).padding(10.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mode == RadarMode.DPC) {
                    MapButton(Icons.Filled.Bolt, if (s.showLightning) "Nascondi fulmini" else "Mostra fulmini", active = s.showLightning) {
                        AppState.update { it.copy(showLightning = !it.showLightning) }
                    }
                }
                MapButton(Icons.Filled.MyLocation, "Centra") { place?.let { state.x = lonToX(it.lon); state.y = latToY(it.lat) } }
                MapLegend(if (mode == RadarMode.DPC) null else layer, Modifier.width(260.dp))
            }
            Text(
                "© OpenStreetMap", color = c.ink, fontSize = TextSize.xs,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(Round.xs).background(c.card.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            if (showOptions) MapOptions(model, layer.takeIf { mode == RadarMode.MODEL }, showLightning, Modifier.align(Alignment.TopCenter)) { playing = false }
        }

        // ---------------- pannello in basso: schede, orario, linea del tempo, fonte
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            MapTab("Radar", tab == null) { playing = false; tab = null }
            AllLayers.forEach { l -> MapTab(l.label, tab == l) { if (tab != l) { playing = false; tab = l } } }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))

        val times: List<LocalDateTime> = when (mode) {
            RadarMode.MODEL -> hd?.times.orEmpty()
            RadarMode.DPC -> remember(dpc) { dpc.orEmpty().map { localDateTime(it.time) } }
        }
        val index = (if (mode == RadarMode.MODEL) hdIndex else dpcIndex).coerceIn(0, (times.size - 1).coerceAtLeast(0))
        val future = mode == RadarMode.DPC && dpc?.getOrNull(index)?.forecast == true
        val busy = if (mode == RadarMode.MODEL) hdLoading else !fake && DpcCache.loading
        val covers = mode == RadarMode.DPC || place == null || modelCovers(model, place.lat, place.lon)
        val title = when {
            mode == RadarMode.MODEL && hdLoading -> hdProgress.ifBlank { "Scarico i dati…" }
            mode == RadarMode.MODEL && hdError != null -> "Errore: $hdError"
            !covers -> if (model == "icond2") "ICON-D2 copre solo il Nord Italia: scegli un altro modello" else "Questo modello non copre la zona: scegli GFS HD"
            mode == RadarMode.DPC && busy -> DpcCache.progress.ifBlank { "Scarico il radar…" }
            mode == RadarMode.DPC && !fake && DpcCache.error != null -> "Errore: ${DpcCache.error}"
            times.isEmpty() -> ""
            else -> (if (fake) "PROVA · " else "") + times[index].format(DateTimeFormatter.ofPattern("EEE", Locale.ITALY)).uppercase(Locale.ITALY) + ", " + fmt.time(times[index]) +
                (if (future) " · previsto" else if (mode == RadarMode.DPC && dpc?.indexOfLast { !it.forecast } == index) " · ultimo dato" else "")
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 24.dp).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = if (future) c.accent else c.ink, fontSize = TextSize.m, fontWeight = FontWeight.Medium, maxLines = 2)
            if (busy) { Gap(10); CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
        }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).border(3.dp, if (times.size > 1) c.ink else c.inkDim, CircleShape).clickable(enabled = times.size > 1) { playing = !playing },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (playing) "Pausa" else "Riproduci",
                    tint = if (times.size > 1) c.ink else c.inkDim, modifier = Modifier.size(30.dp))
            }
            Gap(8)
            if (times.size > 1) TimeRuler(times, index, fmt, Modifier.weight(1f).height(66.dp)) { i ->
                playing = false
                if (mode == RadarMode.MODEL) hdIndex = i else dpcIndex = i
            } else Spacer(Modifier.weight(1f).height(66.dp))
        }
        Row(
            Modifier.fillMaxWidth().clickable { showOptions = !showOptions }.padding(top = 10.dp, bottom = 10.dp).navigationBarsPadding().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                (if (mode == RadarMode.DPC) "Radar Protezione Civile + previsto 60 min" else MapModels.first { it.first == model }.second).uppercase(Locale.ITALY),
                color = c.inkDim, fontSize = TextSize.s, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Gap(6)
            Icon(Icons.Filled.Settings, contentDescription = "Opzioni della mappa", tint = c.inkDim, modifier = Modifier.size(18.dp))
        }
    }
}

/** Opzioni sopra la mappa (che resta visibile): modello, ore, luminosità e fonti. */
@Composable
private fun MapOptions(model: String, layer: MapLayer?, lightning: Boolean, modifier: Modifier, stop: () -> Unit) {
    val c = LocalAppColors.current
    val s = AppState.settings
    Column(
        modifier.statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 64.dp).widthIn(max = 560.dp).fillMaxWidth()
            .shadow(6.dp, Round.m).clip(Round.m).background(c.card).pointerInput(Unit) { detectTapGestures { } }.padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (layer != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MapModels.filter { layer in layersFor(it.first) }.forEach { (id, label) ->
                    Pill(label, model == id) { stop(); AppState.update { it.copy(radarModel = id) } }
                }
            }
            if (model != "multi") Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val opts = listOf(6, 12, 24, 48, 72).filter { it <= modelMaxHours(model) }
                opts.forEach { h -> Pill("$h h", minOf(s.icon2iHours, modelMaxHours(model)) == h) { stop(); AppState.update { it.copy(icon2iHours = h) } } }
            }
        }
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Brightness6, contentDescription = "Luminosità della mappa", tint = c.ink, modifier = Modifier.size(22.dp))
            Gap(8)
            Slider(
                value = s.mapBrightness.toFloat(),
                onValueChange = { v -> AppState.update { it.copy(mapBrightness = (v / 5).roundToInt() * 5) } },
                valueRange = 30f..100f,
                modifier = Modifier.weight(1f),
                colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent),
            )
            Gap(8)
            Text("${s.mapBrightness}%", color = c.inkDim, fontSize = TextSize.s)
        }
        Text(
            when {
                layer == null -> "Radar: Dipartimento della Protezione Civile" + if (lightning) " · Fulmini dal satellite, zone colpite negli ultimi minuti: © EUMETSAT" else ""
                model == "multi" -> "Ogni quarto d'ora, da " + MultiMap.lastUsed.ifEmpty { listOf("più modelli") }.joinToString(", ") +
                    (if (MultiMap.lastMissing.isNotEmpty()) " (manca ${MultiMap.lastMissing.joinToString(", ")})" else "") +
                    " · Dati: ItaliaMeteo / ARPAE, Deutscher Wetterdienst, ECMWF (CC-BY 4.0)"
                model == "wrf" -> "WRF 1,5 km: ItaliaMeteo"
                model == "gfs" -> "GFS 0,25°: NOAA"
                model == "iconeu" -> "ICON-EU 6,5 km: Deutscher Wetterdienst"
                model == "icond2" -> "ICON-D2 2,2 km: Deutscher Wetterdienst"
                model == "ecmwf" -> "ECMWF 0,1°: dati aperti (CC-BY 4.0)"
                else -> "ICON-2I 2,2 km: ItaliaMeteo / ARPAE"
            } + " · Mappa: © OpenStreetMap contributors",
            color = c.inkDim, fontSize = TextSize.xs, modifier = Modifier.padding(horizontal = 14.dp),
        )
    }
}

/** Frecce del vento su una griglia dello schermo; [at] dà le due componenti del vento nel punto. */
private fun DrawScope.drawWind(state: MapState, world: Double, dark: Boolean, at: (Double, Double) -> Pair<Float, Float>?) {
    val stepPx = 56.dp.toPx()
    val len = 18.dp.toPx()
    val col = if (dark) Color.White.copy(alpha = 0.85f) else Color(0xDD1C1B21)
    var sy = stepPx / 2
    while (sy < size.height) {
        var sx = stepPx / 2
        while (sx < size.width) {
            val lat = yToLat(state.y + (sy - size.height / 2) / world)
            val lon = xToLon(state.x + (sx - size.width / 2) / world)
            val w = at(lat, lon)
            if (w != null) {
                val (uu, vv) = w
                val sp = sqrt(uu * uu + vv * vv)
                if (sp > 2f) {
                    val dx = uu / sp; val dy = -vv / sp
                    val tail = Offset(sx - dx * len / 2, sy - dy * len / 2)
                    val tip = Offset(sx + dx * len / 2, sy + dy * len / 2)
                    drawLine(col, tail, tip, 2.dp.toPx(), cap = StrokeCap.Round)
                    val hx = -dx * 6.dp.toPx(); val hy = -dy * 6.dp.toPx()
                    drawLine(col, tip, Offset(tip.x + hx - hy * 0.6f, tip.y + hy + hx * 0.6f), 2.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(col, tip, Offset(tip.x + hx + hy * 0.6f, tip.y + hy - hx * 0.6f), 2.dp.toPx(), cap = StrokeCap.Round)
                }
            }
            sx += stepPx
        }
        sy += stepPx
    }
}
