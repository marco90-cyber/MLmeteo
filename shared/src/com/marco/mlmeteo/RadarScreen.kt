package com.marco.mlmeteo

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
import androidx.compose.foundation.shape.RoundedCornerShape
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
            RAIN -> listOf(
                0.1 to Color(0x009BE7FF), 0.2 to Color(0xAA9BE7FF), 0.5 to Color(0xCC00C8FF), 1.0 to Color(0xDD0096FF),
                2.0 to Color(0xDD00B400), 5.0 to Color(0xEE00E600), 10.0 to Color(0xEEFFFF00), 20.0 to Color(0xEEFF9600),
                40.0 to Color(0xEEFF0000), 70.0 to Color(0xEEC800FF),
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
    val times: List<java.time.LocalDateTime>,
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
    "multi" -> MultiMap.load(progress).toHiRes(MapLayer.RAIN)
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

@Composable
private fun FloatBox(modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(24.dp), content: @Composable () -> Unit) {
    val c = LocalAppColors.current
    Box(modifier.shadow(6.dp, shape).clip(shape).background(c.card)) { content() }
}

@Composable
private fun MapButton(icon: ImageVector, label: String, active: Boolean = false, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(
        Modifier.size(48.dp).shadow(6.dp, CircleShape).clip(CircleShape)
            .background(if (active) c.accentContainer else c.card).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = if (active) c.onAccentContainer else c.ink) }
}

@Composable
private fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(
        Modifier.clip(RoundedCornerShape(18.dp))
            .background(if (selected) c.accentContainer else c.card2)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text, color = if (selected) c.onAccentContainer else c.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun RadarScreen() {
    val c = LocalAppColors.current
    val s = AppState.settings
    val scope = rememberCoroutineScope()
    val place = currentPlace()
    // il radar osservato è solo quello della Protezione Civile; "Previsione" mostra le mappe dei modelli
    var autoForecast by remember { mutableStateOf(false) }
    val mode = if (autoForecast) RadarMode.MODEL else RadarMode.DPC
    val state = remember { MapState(place?.lat ?: 42.0, place?.lon ?: 12.5, 6.0) }
    var playing by remember { mutableStateOf(false) }
    var phase by remember { mutableFloatStateOf(0f) }
    var showSources by remember { mutableStateOf(false) }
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
    var layer by remember { mutableStateOf(MapLayer.RAIN) }
    val model = s.radarModel
    if (layer !in layersFor(model)) layer = MapLayer.RAIN

    var hd by remember { mutableStateOf<HiRes?>(null) }
    var hdIndex by remember { mutableIntStateOf(0) }
    var hdLoading by remember { mutableStateOf(false) }
    var hdProgress by remember { mutableStateOf("") }
    var hdError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(mode, model, layer, s.icon2iHours, reload) {
        if (mode != RadarMode.MODEL) return@LaunchedEffect
        if (layer !in layersFor(model)) { layer = MapLayer.RAIN; return@LaunchedEffect }
        val cached = HiResCache.get(model, layer, s.icon2iHours)
        if (cached != null) { hd = cached; hdIndex = hdIndex.coerceIn(0, (cached.times.size - 1).coerceAtLeast(0)); hdLoading = false; return@LaunchedEffect }
        hdLoading = true
        hdError = null
        hd = null
        HiResCache.clear()
        val name = MapModels.firstOrNull { it.first == model }?.second ?: model
        try {
            val d = loadHiRes(model, layer, s.icon2iHours) { done, total -> hdProgress = "Scarico $name $done/$total…" }
            HiResCache.put(model, layer, s.icon2iHours, d)
            hd = d
            hdIndex = 0
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e // cambiato strato o modello: il nuovo caricamento è già partito, non è un errore
        } catch (e: Exception) {
            hdError = e.message ?: "$name non disponibile"
        }
        hdLoading = false
        hdProgress = ""
    }
    val hdImages = remember(hd, layer) { LruCache<Int, ImageBitmap>(3) }
    fun hdImage(k: Int): ImageBitmap? {
        val d = hd ?: return null
        return hdImages.get(k) ?: d.render(k, layer)?.also { hdImages.put(k, it) }
    }

    // --- animazione con dissolvenza
    LaunchedEffect(playing, mode, model) {
        phase = 0f
        while (playing) {
            for (k in 1..8) {
                delay(if (mode == RadarMode.MODEL) 60 else 80)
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
        RadarMode.DPC -> dpc?.getOrNull(dpcIndex)?.takeIf { !it.forecast && dpcIndex != dpc?.indexOfLast { f -> !f.forecast } }
            ?.let { Instant.ofEpochMilli(it.time) }
        else -> null
    }
    val showLightning = s.showLightning && mode == RadarMode.DPC && dpc?.getOrNull(dpcIndex)?.forecast != true

    val layers = buildList {
        add(baseLayer(c.dark, AppState.settings.mapBrightness / 100f))
        if (showLightning) add(lightningLayer(lightningTime))
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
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
                    if (d != null && d.times.isNotEmpty()) {
                        val n = d.times.size
                        val a = hdImage(hdIndex.coerceIn(0, n - 1))
                        val b = if (phase > 0f) hdImage((hdIndex + 1) % n) else null
                        if (a != null) drawRaster(project, a, d.north, d.south, d.west, d.east, if (b != null) 1f - phase else 1f)
                        if (b != null) drawRaster(project, b, d.north, d.south, d.west, d.east, phase)
                        // frecce del vento su una griglia dello schermo
                        val windFn = d.wind
                        if (windFn != null) {
                            val stepPx = 56.dp.toPx()
                            val len = 18.dp.toPx()
                            val col = if (c.dark) Color.White.copy(alpha = 0.85f) else Color(0xDD1C1B21)
                            var sy = stepPx / 2
                            while (sy < size.height) {
                                var sx = stepPx / 2
                                while (sx < size.width) {
                                    val lat = yToLat(state.y + (sy - size.height / 2) / world)
                                    val lon = xToLon(state.x + (sx - size.width / 2) / world)
                                    val w = windFn(hdIndex.coerceIn(0, n - 1), lat, lon)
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
                    }
                }
            }
            if (place != null) {
                val p = project(place.lat, place.lon)
                drawCircle(Color.White, 8.dp.toPx(), p)
                drawCircle(c.accent, 6.dp.toPx(), p)
            }
        }

        // ---------------- barra in alto
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MapButton(Icons.AutoMirrored.Filled.ArrowBack, "Indietro") { radarBack() }
                FloatBox(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(place?.name ?: "Radar", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text(
                            when {
                                mode == RadarMode.DPC -> "Radar Protezione Civile + previsto 60 min"
                                model == "multi" -> "Media pesata di " + MultiMap.lastUsed.ifEmpty { listOf("4 modelli") }.joinToString(", ") +
                                    (if (MultiMap.lastMissing.isNotEmpty()) " (manca ${MultiMap.lastMissing.joinToString(", ")})" else "")
                                model == "wrf" -> "Previsione WRF (1,5 km)"
                                model == "gfs" -> "Previsione GFS HD (0,25°)"
                                model == "iconeu" -> "Previsione ICON-EU (6,5 km)"
                                model == "icond2" -> "Previsione ICON-D2 (2,2 km)"
                                model == "ecmwf" -> "Previsione ECMWF HD (0,1°)"
                                else -> "Previsione ICON-2I (2,2 km)"
                            },
                            color = c.inkDim, fontSize = 12.sp, maxLines = 1,
                        )
                    }
                }
                MapButton(Icons.Filled.Brightness6, "Luminosità della mappa", active = showSources) { showSources = !showSources }
            }
            FloatBox(Modifier.fillMaxWidth(0.8f).align(Alignment.CenterHorizontally), RoundedCornerShape(22.dp)) {
                Segmented(listOf("obs" to "Radar", "fc" to "Previsione"), if (autoForecast) "fc" else "obs") {
                    autoForecast = it == "fc"; playing = false
                }
            }
        }

        // ---------------- pulsanti laterali
        Column(Modifier.align(Alignment.CenterEnd).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            MapButton(Icons.Filled.MyLocation, "Centra") {
                place?.let { state.x = lonToX(it.lon); state.y = latToY(it.lat) }
            }
            if (mode != RadarMode.MODEL) {
                MapButton(Icons.Filled.Bolt, if (s.showLightning) "Nascondi fulmini" else "Mostra fulmini", active = s.showLightning) {
                    AppState.update { it.copy(showLightning = !it.showLightning) }
                }
            }
        }

        // ---------------- pannello in basso
        FloatBox(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (mode == RadarMode.MODEL) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MapModels.forEach { (id, label) ->
                            Pill(label, model == id) { playing = false; AppState.update { it.copy(radarModel = id) } }
                        }
                        val opts = listOf(6, 12, 24, 48, 72).filter { it <= modelMaxHours(model) }
                        val next = opts.firstOrNull { it > s.icon2iHours } ?: opts.first()
                        Pill("+${minOf(s.icon2iHours, modelMaxHours(model))} h", false) { playing = false; AppState.update { it.copy(icon2iHours = next) } }
                    }
                    Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        layersFor(model).forEach { l ->
                            Pill(l.label, layer == l) { playing = false; layer = l }
                        }
                    }
                }
                var label = ""
                var future = false
                var count = 0
                var index = 0
                var busy = false
                when (mode) {
                    RadarMode.MODEL -> {
                        val d = hd
                        count = d?.times?.size ?: 0
                        index = hdIndex
                        busy = hdLoading
                        label = when {
                            hdLoading -> hdProgress.ifBlank { "Scarico i dati…" }
                            hdError != null -> "Errore: $hdError"
                            d != null && count > 0 -> d.times[hdIndex.coerceIn(0, count - 1)]
                                .format(DateTimeFormatter.ofPattern("EEE d · HH:mm", Locale.ITALY)).replaceFirstChar { it.uppercase() } +
                                " · corsa ${d.run.substring(8)}:00 UTC"
                            else -> ""
                        }
                        val covers = place == null || modelCovers(model, place.lat, place.lon)
                        if (!covers && !hdLoading) label = if (model == "icond2") "ICON-D2 copre solo il Nord Italia: scegli un altro modello"
                            else "Questo modello non copre la zona: scegli GFS HD"
                    }
                    RadarMode.DPC -> {
                        val l = dpc
                        count = l?.size ?: 0
                        index = dpcIndex
                        busy = !fake && DpcCache.loading
                        val f = l?.getOrNull(dpcIndex)
                        future = f?.forecast == true
                        val at = f?.let { localDateTime(it.time).format(DateTimeFormatter.ofPattern("HH:mm", Locale.ITALY)) + if (it.forecast) " · previsto" else "" }
                        label = when {
                            fake && at != null -> "PROVA · $at"
                            DpcCache.loading -> DpcCache.progress.ifBlank { "Scarico il radar…" }
                            DpcCache.error != null -> "Errore: ${DpcCache.error}"
                            at != null -> at + if (l?.indexOfLast { !it.forecast } == dpcIndex) " · ultimo dato" else ""
                            else -> ""
                        }
                    }
                }
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(c.accentContainer).clickable { playing = !playing },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, contentDescription = if (playing) "Pausa" else "Riproduci",
                            tint = c.onAccentContainer)
                    }
                    Gap(12)
                    Text(
                        label, color = if (future) c.accent else c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium,
                        maxLines = 2, modifier = Modifier.weight(1f),
                    )
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Gap(8)
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).background(c.card2).clickable {
                            playing = false
                            Tiles.clearFailed()
                            when (mode) {
                                RadarMode.DPC -> if (!fake) scope.launch { DpcCache.ensure(force = true) }
                                RadarMode.MODEL -> { HiResCache.clear(); reload++ }
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Refresh, contentDescription = "Ricarica", tint = c.ink) }
                }
                if (count > 1) {
                    Slider(
                        value = index.coerceIn(0, count - 1).toFloat(),
                        onValueChange = { v ->
                            playing = false
                            val r = v.roundToInt()
                            when (mode) {
                                RadarMode.MODEL -> hdIndex = r
                                RadarMode.DPC -> dpcIndex = r
                            }
                        },
                        valueRange = 0f..(count - 1).toFloat(),
                    )
                }
                Legend(if (mode == RadarMode.MODEL) layer else MapLayer.RAIN, mode == RadarMode.MODEL)
                if (showLightning) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Bolt, contentDescription = null, tint = Color(0xFFFFB300), modifier = Modifier.size(14.dp))
                        Text(" Fulmini dal satellite: zone colpite negli ultimi minuti", color = c.inkDim, fontSize = 12.sp)
                    }
                }
                Text(
                    "© OpenStreetMap contributors · " + when {
                        mode == RadarMode.DPC -> "Radar: Dipartimento della Protezione Civile"
                        model == "wrf" -> "WRF: ItaliaMeteo"
                        model == "multi" -> "Multimodello: ItaliaMeteo / ARPAE, Deutscher Wetterdienst, ECMWF (CC-BY 4.0)"
                        model == "gfs" -> "GFS: NOAA"
                        model == "iconeu" || model == "icond2" -> "ICON: Deutscher Wetterdienst"
                        model == "ecmwf" -> "ECMWF open data (CC-BY 4.0)"
                        else -> "ICON-2I: ItaliaMeteo / ARPAE"
                    } + if (showLightning) " · Fulmini: © EUMETSAT" else "",
                    color = c.inkDim, fontSize = 11.sp,
                )
            }
        }

        // ---------------- luminosità della mappa: pannello sottile sopra la mappa (niente finestra a tutto schermo),
        // così mentre muovi il cursore si vede subito l'effetto sulla mappa
        if (showSources) {
            FloatBox(
                Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 150.dp, start = 24.dp, end = 24.dp).fillMaxWidth(),
                RoundedCornerShape(22.dp),
            ) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Brightness6, contentDescription = null, tint = c.ink, modifier = Modifier.size(22.dp))
                    Gap(8)
                    Slider(
                        value = s.mapBrightness.toFloat(),
                        onValueChange = { v -> AppState.update { it.copy(mapBrightness = (v / 5).roundToInt() * 5) } },
                        valueRange = 30f..100f,
                        modifier = Modifier.weight(1f),
                        colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent),
                    )
                    Gap(8)
                    Text("${s.mapBrightness}%", color = c.inkDim, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun Legend(layer: MapLayer, forecast: Boolean) {
    val c = LocalAppColors.current
    val stops = layer.stops
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (forecast) "${layer.label} (${layer.unit})" else "Pioggia", color = c.ink, fontSize = 12.sp)
        Gap(8)
        Canvas(Modifier.weight(1f).height(10.dp)) {
            drawRoundRect(
                Brush.horizontalGradient(stops.drop(1).map { it.second.copy(alpha = 1f) }),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
            )
        }
        Gap(8)
        Text(
            if (forecast) "${stops.first().first.let { if (it < 1) it.toString().replace('.', ',') else it.roundToInt().toString() }}–${stops.last().first.roundToInt()}"
            else "debole → forte",
            color = c.ink, fontSize = 12.sp,
        )
    }
}
