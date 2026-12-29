package com.marco.mlmeteo

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ------------------------------------------------------------------ disegno comune

/** Trasforma i valori (uno per pixel) in colori, con le linee di livello per isobare e 850 hPa. */
object Paint {
    private fun pixels(vals: FloatArray, w: Int, h: Int, layer: MapLayer): IntArray {
        val stops = layer.stops
        val lo = stops.first().first
        val hi = stops.last().first
        val lut = IntArray(512) { i -> colorAt(lo + (hi - lo) * i / 511.0, stops).toArgb() }
        val px = IntArray(w * h)
        for (p in px.indices) {
            val v = vals[p]
            px[p] = if (v.isNaN() || v < lo) 0 else lut[(((v - lo) / (hi - lo)) * 511).toInt().coerceIn(0, 511)]
        }
        val step = layer.contour
        if (step > 0) {
            val line = 0xEEFFFFFF.toInt()
            val strong = 0xFFFFFFFF.toInt()
            fun band(v: Float) = floor(v / step).toInt()
            for (j in 0 until h - 1) for (i in 0 until w - 1) {
                val p = j * w + i
                val v = vals[p]
                if (v.isNaN()) continue
                val r = vals[p + 1]; val d = vals[p + w]
                val b = band(v)
                if ((!r.isNaN() && band(r) != b) || (!d.isNaN() && band(d) != b)) {
                    val lvl = maxOf(b, if (r.isNaN()) b else band(r), if (d.isNaN()) b else band(d)) * step
                    px[p] = if (layer == MapLayer.T850 && Math.abs(lvl) < 0.01) 0xFF1565C0.toInt()
                    else if (layer == MapLayer.PRESSURE && (lvl.roundToInt() % 20 == 0)) strong else line
                }
            }
        }
        return px
    }

    fun bitmap(vals: FloatArray, w: Int, h: Int, layer: MapLayer): ImageBitmap =
        imageFromPixels(pixels(vals, w, h, layer), w, h)
}

/** Griglia regolare lat/lon (righe da sud a nord). */
class RegGrid(val ni: Int, val nj: Int, val south: Double, val west: Double, val dlat: Double, val dlon: Double) {
    val north get() = south + dlat * (nj - 1)
    val east get() = west + dlon * (ni - 1)

    /** Valore interpolato (bilineare) nel punto; NaN fuori dalla griglia. */
    fun sample(v: FloatArray, lat: Double, lon: Double): Float {
        val fy = (lat - south) / dlat
        val fx = (lon - west) / dlon
        if (fy < 0 || fx < 0 || fy > nj - 1 || fx > ni - 1) return Float.NaN
        val j = fy.toInt().coerceAtMost(nj - 2); val i = fx.toInt().coerceAtMost(ni - 2)
        val ty = (fy - j).toFloat(); val tx = (fx - i).toFloat()
        val a = v[j * ni + i]; val b = v[j * ni + i + 1]
        val c = v[(j + 1) * ni + i]; val d = v[(j + 1) * ni + i + 1]
        if (a.isNaN() || b.isNaN() || c.isNaN() || d.isNaN()) {
            return listOf(a, b, c, d).filter { !it.isNaN() }.let { if (it.isEmpty()) Float.NaN else it.average().toFloat() }
        }
        return (a * (1 - tx) + b * tx) * (1 - ty) + (c * (1 - tx) + d * tx) * ty
    }

    /** Disegno morbido (bilineare) in proiezione Web Mercator. */
    fun render(layer: MapLayer, outW: Int = 1100, value: (Double, Double) -> Float): ImageBitmap {
        val dx = lonToX(east) - lonToX(west)
        val dy = latToY(south) - latToY(north)
        val h = (outW * dy / dx).roundToInt().coerceAtLeast(1)
        val y0 = latToY(north); val y1 = latToY(south)
        val lons = DoubleArray(outW) { i -> west + (east - west) * (i + 0.5) / outW }
        val vals = FloatArray(outW * h)
        for (j in 0 until h) {
            val lat = yToLat(y0 + (j + 0.5) / h * (y1 - y0))
            for (i in 0 until outW) vals[j * outW + i] = value(lat, lons[i])
        }
        return Paint.bitmap(vals, outW, h, layer)
    }
}

/** Dati di un modello su griglia regolare, pronti da disegnare. */
class GridData(
    val run: String,
    val times: List<LocalDateTime>,
    val grid: RegGrid,
    val values: List<FloatArray>,
    val u: List<FloatArray>? = null,
    val v: List<FloatArray>? = null,
) {
    fun render(k: Int, layer: MapLayer): ImageBitmap? {
        if (layer == MapLayer.WIND) {
            val us = u?.getOrNull(k) ?: return null
            val vs = v?.getOrNull(k) ?: return null
            return grid.render(layer) { lat, lon ->
                val a = grid.sample(us, lat, lon); val b = grid.sample(vs, lat, lon)
                sqrt(a * a + b * b)
            }
        }
        val vals = values.getOrNull(k) ?: return null
        return grid.render(layer) { lat, lon -> grid.sample(vals, lat, lon) }
    }

    private fun windAt(k: Int, lat: Double, lon: Double): Pair<Float, Float>? {
        val us = u?.getOrNull(k) ?: return null
        val vs = v?.getOrNull(k) ?: return null
        val a = grid.sample(us, lat, lon); val b = grid.sample(vs, lat, lon)
        return if (a.isNaN() || b.isNaN()) null else a to b
    }

    /** Vento nel punto, per le frecce sulla mappa (solo per lo strato del vento). */
    fun windFn(layer: MapLayer): ((Int, Double, Double) -> Pair<Float, Float>?)? = if (layer == MapLayer.WIND) ::windAt else null

    fun toHiRes(layer: MapLayer) = HiRes(run, times, grid.north, grid.south, grid.west, grid.east, render = ::render, wind = windFn(layer))
}

/** Area ritagliata dai modelli europei/globali (Italia, mari vicini, Tunisia e costa libica). */
private const val CROP_S = 31.0
private const val CROP_N = 50.0
private const val CROP_W = 2.0
private const val CROP_E = 24.0

private fun httpGet(url: String, range: Pair<Long, Long>? = null): ByteArray? = Net.getBytes(url, 20000, 40000, range)

/** Variabili da scaricare per uno strato; [tf] converte i valori nell'unità mostrata (null = già pronti). */
internal class Spec(
    val vars: List<String>,
    /** Grandezze cumulate dall'inizio della corsa (pioggia, neve): si mostra l'intensità oraria. */
    val accumulated: Boolean = false,
    val tf: ((Float) -> Float)? = null,
)

/**
 * Scarica lo strato per i passi [steps] (ore dall'inizio della corsa) e lo prepara per il disegno.
 * [before] è il passo precedente al primo: serve solo per le grandezze cumulate.
 * [field] legge una variabile a un certo passo (null = manca, e quell'ora si salta).
 */
internal suspend fun loadGrid(
    run: ZonedDateTime, steps: List<Int>, before: Int, sp: Spec, layer: MapLayer, progress: (Int, Int) -> Unit,
    cleanCache: (List<Int>) -> Unit, field: (step: Int, variable: String) -> Grib.Field?,
): GridData {
    val need = if (sp.accumulated && before >= 0) listOf(before) + steps else steps
    val out = downloadSteps(sp.vars.size, need, progress) { v, st -> field(st, sp.vars[v]) }
    fun has(st: Int) = sp.vars.indices.all { out.containsKey(it to st) }
    fun previous(st: Int) = need.lastOrNull { it < st }
    val ok = steps.filter { st -> has(st) && (!sp.accumulated || st == 0 || previous(st)?.let { has(it) } == true) }
    if (ok.isEmpty()) throw IOException("Dati non disponibili")
    withContext(Dispatchers.IO) { cleanCache(need) }
    return withContext(Dispatchers.Default) {
        val g = out.getValue(0 to ok.first())
        val grid = RegGrid(g.ni, g.nj, g.south, g.west, g.dlat, g.dlon)
        fun raw(v: Int, st: Int) = out.getValue(v to st).values
        fun converted(v: Int) = ok.map { st -> raw(v, st).let { a -> if (sp.tf == null) a else FloatArray(a.size) { sp.tf.invoke(a[it]) } } }
        fun hourly(st: Int): FloatArray {
            val res = FloatArray(grid.ni * grid.nj)
            val prev = previous(st) ?: return res
            for (v in sp.vars.indices) {
                val a = raw(v, st); val p = raw(v, prev)
                for (i in res.indices) {
                    val diff = a[i] - p[i]
                    res[i] += ((sp.tf?.invoke(diff) ?: diff) / (st - prev)).coerceAtLeast(0f)
                }
            }
            return res
        }
        val runId = run.format(DateTimeFormatter.ofPattern("yyyyMMddHH"))
        val times = ok.map { run.plusHours(it.toLong()).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime() }
        when {
            sp.accumulated -> GridData(runId, times, grid, ok.map { hourly(it) })
            layer == MapLayer.WIND -> GridData(runId, times, grid, emptyList(), converted(0), converted(1))
            else -> GridData(runId, times, grid, converted(0))
        }
    }
}

/** Le ultime [count] corse di un modello che parte ogni [every] ore ed è pronto dopo [delay] ore. */
internal fun lastRuns(now: ZonedDateTime, every: Int, delay: Long, count: Int): List<ZonedDateTime> {
    val t = now.minusHours(delay).truncatedTo(ChronoUnit.HOURS)
    val newest = t.withHour(t.hour / every * every)
    return List(count) { newest.minusHours(it * every.toLong()) }
}

/** Ore intere passate dall'inizio della corsa. */
internal fun hoursSince(run: ZonedDateTime, now: ZonedDateTime): Int = Duration.between(run, now).toHours().toInt().coerceAtLeast(0)

// ------------------------------------------------------------------ DWD: ICON-EU e ICON-D2

/**
 * Modelli del servizio meteo tedesco (opendata.dwd.de, percorso "v1").
 * I file sono sulla griglia a triangoli originale del modello: le posizioni dei punti stanno
 * in CLAT e CLON, e i valori vengono riportati su una griglia regolare.
 * ICON-EU: 6,5 km su tutta Europa, ora per ora fino a 78 ore (poi ogni 3).
 * ICON-D2: 2,2 km su Germania, Alpi e Nord Italia (fino a circa 43° N), 48 ore.
 */
class Dwd(private val model: String) {
    private val eu = model == "icon-eu"

    // griglia regolare di destinazione
    private val south = if (eu) CROP_S else 43.2
    private val west = CROP_W
    private val cell = if (eu) 0.0625 else 0.025
    private val ni = (((if (eu) CROP_E else 20.0) - west) / cell).toInt() + 1
    private val nj = (((if (eu) CROP_N else 50.0) - south) / cell).toInt() + 1

    /** Per ogni nodo della griglia regolare, il punto del modello più vicino (-1 se fuori dal modello). */
    private var nearest: IntArray? = null
    private val nearestLock = Any()

    val layers: List<MapLayer> = buildList {
        addAll(listOf(MapLayer.RAIN, MapLayer.TEMP, MapLayer.WIND, MapLayer.GUST, MapLayer.CLOUD,
            MapLayer.CLOUD_LOW, MapLayer.CLOUD_MID, MapLayer.CLOUD_HIGH, MapLayer.SNOW, MapLayer.PRESSURE, MapLayer.CAPE))
        add(MapLayer.T850)
        if (!eu) { add(MapLayer.DBZ); add(MapLayer.LPI) }
        addAll(listOf(MapLayer.FREEZING, MapLayer.SNOWLINE, MapLayer.SNOW_DEPTH))
    }

    fun contains(lat: Double, lon: Double) =
        if (eu) lat in CROP_S..CROP_N && lon in CROP_W..CROP_E else lat in 43.4..58.0 && lon in -3.7..20.1

    private fun spec(layer: MapLayer): Spec = when (layer) {
        MapLayer.RAIN -> Spec(listOf("tot_prec"), accumulated = true)
        MapLayer.SNOW -> Spec(listOf("snow_gsp", "snow_con"), accumulated = true)
        MapLayer.TEMP -> Spec(listOf("t_2m")) { it - 273.15f }
        MapLayer.WIND -> Spec(listOf("u_10m", "v_10m")) { it * 3.6f }
        MapLayer.GUST -> Spec(listOf("vmax_10m")) { it * 3.6f }
        MapLayer.CLOUD -> Spec(listOf("clct"))
        MapLayer.CLOUD_LOW -> Spec(listOf("clcl"))
        MapLayer.CLOUD_MID -> Spec(listOf("clcm"))
        MapLayer.CLOUD_HIGH -> Spec(listOf("clch"))
        MapLayer.PRESSURE -> Spec(listOf("pmsl")) { it / 100f }
        MapLayer.CAPE -> Spec(listOf("cape_ml"))
        MapLayer.T850 -> Spec(listOf("t@850")) { it - 273.15f }
        MapLayer.FREEZING -> Spec(listOf("hzerocl")) { if (it < 0) Float.NaN else it }
        MapLayer.SNOWLINE -> Spec(listOf("snowlmt")) { if (it < 0) Float.NaN else it }
        MapLayer.SNOW_DEPTH -> Spec(listOf("h_snow")) { it * 100f }
        MapLayer.DBZ -> Spec(listOf("dbz_cmax"))
        MapLayer.LPI -> Spec(listOf("lpi"))
        else -> throw IOException("Strato non disponibile con questo modello")
    }

    private fun url(run: ZonedDateTime, step: Int, v: String): String {
        val r = run.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH"))
        val dir = if (v.contains('@')) v.split('@').let { (name, lev) -> "${name.uppercase()}/lvt1/100/lv1/${lev.toInt() * 100}" }
            else v.uppercase()
        return "https://opendata.dwd.de/weather/nwp/v1/m/$model/p/$dir/r/$r%3A00/s/PT${String.format("%03d", step)}H00M.grib2"
    }

    private fun key(u: String) = cacheKey(u) + ".grib"

    /** Scarica (o legge dalla cache) il campo: un valore per ogni punto del modello. */
    private fun points(run: ZonedDateTime, step: Int, v: String): FloatArray? {
        val u = url(run, step, v)
        val bytes = cachedGrib(File(modelCacheDir, "$model/" + key(u))) { httpGet(u) } ?: return null
        return try { Grib.values(Grib.first(bytes)) } catch (e: Exception) { null }
    }

    private fun nearestFor(run: ZonedDateTime): IntArray? = synchronized(nearestLock) {
        nearest?.let { return it }
        val lats = points(run, 0, "clat") ?: return null
        val lons = points(run, 0, "clon") ?: return null
        val out = IntArray(ni * nj) { -1 }
        val best = FloatArray(ni * nj) { 2.6f } // distanza massima: 1,6 celle (al quadrato)
        val kx = kotlin.math.cos(Math.toRadians(south + nj * cell / 2)).toFloat()
        for (p in 0 until minOf(lats.size, lons.size)) {
            val fx = ((lons[p] - west) / cell).toFloat()
            val fy = ((lats[p] - south) / cell).toFloat()
            if (fx < -3 || fy < -3 || fx > ni + 2 || fy > nj + 2) continue
            val cx = Math.round(fx)
            val cy = Math.round(fy)
            for (y in maxOf(cy - 2, 0)..minOf(cy + 2, nj - 1)) {
                for (x in maxOf(cx - 2, 0)..minOf(cx + 2, ni - 1)) {
                    val dx = (x - fx) * kx
                    val dy = y - fy
                    val dist = dx * dx + dy * dy
                    val i = y * ni + x
                    if (dist < best[i]) { best[i] = dist; out[i] = p }
                }
            }
        }
        out.also { nearest = it }
    }

    /** Il campo riportato sulla griglia regolare. */
    private fun field(run: ZonedDateTime, step: Int, v: String): Grib.Field? {
        val values = points(run, step, v) ?: return null
        val map = nearestFor(run) ?: return null
        val out = FloatArray(ni * nj) { val p = map[it]; if (p >= 0 && p < values.size) values[p] else Float.NaN }
        return Grib.Field(ni, nj, south, west, cell, cell, out)
    }

    suspend fun load(layer: MapLayer, hours: Int, progress: (Int, Int) -> Unit): GridData {
        val sp = spec(layer)
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        val maxStep = if (eu) 120 else 48
        // corse ogni 3 ore, pronte circa 3 ore dopo (ICON-D2 dopo 2 ore)
        return firstWorkingRun(lastRuns(now, every = 3, delay = if (eu) 3 else 2, count = 4), "Modello non disponibile") { run ->
            val first = hoursSince(run, now)
            val steps = ArrayList<Int>()
            var s = first
            while (s <= (first + hours).coerceAtMost(maxStep)) {
                steps += s
                // ora per ora nelle prime 24 ore, poi ogni 3 ore (meno dati da scaricare)
                s = if (s < first + 24 && s < 78) s + 1 else (s / 3 + 1) * 3
            }
            withContext(Dispatchers.IO) { field(run, steps.first(), sp.vars[0]) } ?: throw IOException("Corsa non ancora disponibile")
            loadGrid(run, steps, first - 1, sp, layer, progress,
                cleanCache = { need -> keepOnly(File(modelCacheDir, model), sp.vars.flatMap { v -> need.map { key(url(run, it, v)) } }.toSet()) },
            ) { st, v -> field(run, st, v) }
        }
    }
}

object IconEu { val m = Dwd("icon-eu") }
object IconD2 { val m = Dwd("icon-d2") }

// ------------------------------------------------------------------ ECMWF (dati aperti, 0,1°)

/**
 * ECMWF IFS, dati aperti a 0,1° (data.ecmwf.int). Corse delle 00 e 12 UTC, ogni 3 ore
 * fino a 144 ore. Per ogni passo c'è un indice JSON con la posizione di ogni campo nel file:
 * l'app scarica solo i campi che servono (richieste HTTP Range).
 */
object Ecmwf {
    val layers = listOf(MapLayer.RAIN, MapLayer.TEMP, MapLayer.WIND, MapLayer.GUST, MapLayer.CLOUD,
        MapLayer.CLOUD_LOW, MapLayer.CLOUD_MID, MapLayer.CLOUD_HIGH, MapLayer.SNOW, MapLayer.PRESSURE, MapLayer.CAPE, MapLayer.T850)

    fun contains(lat: Double, lon: Double) = lat in CROP_S..CROP_N && lon in CROP_W..CROP_E

    private fun spec(layer: MapLayer): Spec = when (layer) {
        MapLayer.RAIN -> Spec(listOf("tp"), accumulated = true) { it * 1000f }
        MapLayer.SNOW -> Spec(listOf("sf"), accumulated = true) { it * 1000f }
        MapLayer.TEMP -> Spec(listOf("2t")) { it - 273.15f }
        MapLayer.WIND -> Spec(listOf("10u", "10v")) { it * 3.6f }
        MapLayer.GUST -> Spec(listOf("10fg")) { it * 3.6f }
        MapLayer.CLOUD -> Spec(listOf("tcc")) { it * 100f }
        MapLayer.CLOUD_LOW -> Spec(listOf("lcc")) { it * 100f }
        MapLayer.CLOUD_MID -> Spec(listOf("mcc")) { it * 100f }
        MapLayer.CLOUD_HIGH -> Spec(listOf("hcc")) { it * 100f }
        MapLayer.PRESSURE -> Spec(listOf("msl")) { it / 100f }
        MapLayer.CAPE -> Spec(listOf("mucape"))
        MapLayer.T850 -> Spec(listOf("t@850")) { it - 273.15f }
        else -> throw IOException("Strato non disponibile con ECMWF")
    }

    /** A 0,1° i campi di superficie ("sfc") e quelli in quota ("pl") stanno in file separati. */
    private fun base(run: ZonedDateTime, step: Int, v: String): String {
        val kind = if (v.contains('@')) "pl" else "sfc"
        val d = run.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val h = run.format(DateTimeFormatter.ofPattern("HH"))
        return "https://data.ecmwf.int/forecasts/$d/${h}z/ifs/0p1/oper/$d${h}0000-${step}h-oper-fc-$kind"
    }

    private val decodeLock = Any()

    private val indexCache = HashMap<String, List<String>>()

    private fun index(run: ZonedDateTime, step: Int, v: String): List<String>? {
        val u = base(run, step, v) + ".index"
        synchronized(indexCache) { indexCache[u]?.let { return it } }
        val txt = httpGet(u)?.toString(Charsets.UTF_8) ?: return null
        val lines = txt.lines().filter { it.isNotBlank() }
        synchronized(indexCache) { indexCache[u] = lines }
        return lines
    }

    private fun jsonStr(line: String, k: String) = Regex("\"$k\": *\"([^\"]*)\"").find(line)?.groupValues?.get(1)
    private fun jsonNum(line: String, k: String) = Regex("\"$k\": *(\\d+)").find(line)?.groupValues?.get(1)?.toLong()

    private fun key(run: ZonedDateTime, step: Int, v: String) = cacheKey(base(run, step, v) + v) + ".grib"

    private fun field(run: ZonedDateTime, step: Int, v: String): Grib.Field? {
        val (param, lev) = if (v.contains('@')) v.split('@').let { it[0] to it[1] } else v to null
        val bytes = cachedGrib(File(modelCacheDir, "ecmwf/" + key(run, step, v))) {
            val idx = index(run, step, v) ?: return null
            val line = idx.firstOrNull { l ->
                jsonStr(l, "param") == param && (if (lev == null) jsonStr(l, "levtype") == "sfc" else jsonStr(l, "levelist") == lev)
            } ?: return null
            val off = jsonNum(line, "_offset") ?: return null
            val len = jsonNum(line, "_length") ?: return null
            httpGet(base(run, step, v) + ".grib2", off to len)
        } ?: return null
        // il campo intero è di 6,5 milioni di punti: uno alla volta, per non finire la memoria
        return synchronized(decodeLock) {
            try { Grib.crop(Grib.decode(Grib.first(bytes)), CROP_S, CROP_N, CROP_W, CROP_E) } catch (e: Exception) { null }
        }
    }

    suspend fun load(layer: MapLayer, hours: Int, progress: (Int, Int) -> Unit): GridData {
        val sp = spec(layer)
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        // corse 00 e 12 UTC; i file a 0,1° sono completi circa 10 ore dopo
        return firstWorkingRun(lastRuns(now, every = 12, delay = 10, count = 3), "ECMWF non disponibile") { run ->
            val first = hoursSince(run, now) / 3 * 3
            val last = maxOf((first + hours).coerceAtMost(144), first + 3)
            val steps = (first..last step 3).toList()
            withContext(Dispatchers.IO) { index(run, steps.last(), sp.vars[0]) } ?: throw IOException("Corsa non ancora disponibile")
            loadGrid(run, steps, first - 3, sp, layer, progress,
                cleanCache = { need -> keepOnly(File(modelCacheDir, "ecmwf"), sp.vars.flatMap { v -> need.map { key(run, it, v) } }.toSet()) },
            ) { st, v -> field(run, st, v) }
        }
    }
}
