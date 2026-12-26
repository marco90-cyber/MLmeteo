package com.marco.mlmeteo

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

// ------------------------------------------------------------------ disegno comune

/** Trasforma i valori (uno per pixel) in colori, con le linee di livello per isobare e 850 hPa. */
object Paint {
    fun pixels(vals: FloatArray, w: Int, h: Int, layer: MapLayer): IntArray {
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

    fun windAt(k: Int, lat: Double, lon: Double): Pair<Float, Float>? {
        val us = u?.getOrNull(k) ?: return null
        val vs = v?.getOrNull(k) ?: return null
        val a = grid.sample(us, lat, lon); val b = grid.sample(vs, lat, lon)
        return if (a.isNaN() || b.isNaN()) null else a to b
    }

    fun toHiRes(layer: MapLayer) = HiRes(run, times, grid.north, grid.south, grid.west, grid.east,
        render = { k, l -> render(k, l) },
        wind = if (layer == MapLayer.WIND) { k, lat, lon -> windAt(k, lat, lon) } else null)
}

/** Area ritagliata dai modelli europei/globali (Italia e mari vicini). */
private const val CROP_S = 34.0
private const val CROP_N = 50.0
private const val CROP_W = 2.0
private const val CROP_E = 24.0

private fun httpGet(url: String, range: Pair<Long, Long>? = null): ByteArray? = Net.getBytes(url, 20000, 40000, range)

private fun localTime(utc: ZonedDateTime): LocalDateTime = utc.withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime()

/** Valori trasformati e (per le grandezze cumulate) trasformati in intensità orarie. */
private class Spec(
    val vars: List<String>,
    val accumulated: Boolean = false,
    val tf: (Float) -> Float = { it },
)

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
    lateinit var cacheDir: File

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
        val bytes = cachedGrib(File(cacheDir, "$model/" + key(u))) { httpGet(u) } ?: return null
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

    suspend fun load(layer: MapLayer, hours: Int, progress: (Int, Int) -> Unit): GridData = coroutineScope {
        val sp = spec(layer)
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        // corse ogni 3 ore, pronte circa 3 ore dopo (ICON-D2 dopo 2 ore)
        var cand = now.minusHours(if (eu) 3 else 2).withMinute(0).withSecond(0).withNano(0)
        cand = cand.withHour(cand.hour / 3 * 3)
        val maxStep = if (eu) 120 else 48
        var lastError: Exception? = null
        repeat(4) {
            val run = cand
            cand = cand.minusHours(3)
            try {
                val first = (Duration.between(run, now).toMinutes() / 60).toInt().coerceAtLeast(0)
                val steps = ArrayList<Int>()
                var s = first
                while (s <= (first + hours).coerceAtMost(maxStep)) {
                    steps += s
                    // ora per ora nelle prime 24 ore, poi ogni 3 ore (meno dati da scaricare)
                    s = if (s < first + 24 && s < 78) s + 1 else (s / 3 + 1) * 3
                }
                withContext(Dispatchers.IO) { field(run, steps.first(), sp.vars[0]) } ?: throw IOException("Corsa non ancora disponibile")
                val need = (if (sp.accumulated) listOf((first - 1).coerceAtLeast(0)) + steps else steps).distinct()
                val total = need.size * sp.vars.size
                var done = 0
                val out = HashMap<String, Grib.Field>()
                val jobs = sp.vars.indices.flatMap { vi -> need.map { vi to it } }
                for (chunk in jobs.chunked(4)) {
                    chunk.map { (vi, st) ->
                        async(Dispatchers.IO) {
                            val f = field(run, st, sp.vars[vi])
                            synchronized(out) { if (f != null) out["$vi/$st"] = f; done++ }
                            progress(done, total)
                        }
                    }.awaitAll()
                }
                val ok = steps.filter { st ->
                    sp.vars.indices.all { out.containsKey("$it/$st") } &&
                        (!sp.accumulated || st == 0 || sp.vars.indices.all { vi -> out.containsKey("$vi/${need.lastOrNull { p -> p < st } ?: -1}") })
                }
                if (ok.isEmpty()) throw IOException("Dati non disponibili")
                withContext(Dispatchers.IO) {
                    val keep = sp.vars.flatMap { v -> need.map { st -> key(url(run, st, v)) } }.toSet()
                    File(cacheDir, model).listFiles()?.forEach { if (it.name !in keep) it.delete() }
                }
                val g0 = out["0/${ok.first()}"]!!
                val grid = RegGrid(g0.ni, g0.nj, g0.south, g0.west, g0.dlat, g0.dlon)
                val data = withContext(Dispatchers.Default) {
                    fun f(vi: Int, st: Int) = out["$vi/$st"]!!.values
                    val runId = run.format(DateTimeFormatter.ofPattern("yyyyMMddHH"))
                    val times = ok.map { localTime(run.plusHours(it.toLong())) }
                    when {
                        sp.accumulated -> GridData(runId, times, grid, ok.map { st ->
                            val prev = need.lastOrNull { it < st }
                            val res = FloatArray(grid.ni * grid.nj)
                            if (st > 0 && prev != null) {
                                val gap = (st - prev).toFloat()
                                for (vi in sp.vars.indices) {
                                    val a = f(vi, st); val p = f(vi, prev)
                                    for (i in res.indices) res[i] += ((a[i] - p[i]) / gap).coerceAtLeast(0f)
                                }
                            }
                            res
                        })
                        layer == MapLayer.WIND -> GridData(runId, times, grid, emptyList(),
                            ok.map { st -> f(0, st).let { a -> FloatArray(a.size) { sp.tf(a[it]) } } },
                            ok.map { st -> f(1, st).let { a -> FloatArray(a.size) { sp.tf(a[it]) } } })
                        else -> GridData(runId, times, grid, ok.map { st -> f(0, st).let { a -> FloatArray(a.size) { sp.tf(a[it]) } } })
                    }
                }
                return@coroutineScope data
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Modello non disponibile")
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
    lateinit var cacheDir: File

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

    private fun field(run: ZonedDateTime, step: Int, v: String): Grib.Field? {
        val (param, lev) = if (v.contains('@')) v.split('@').let { it[0] to it[1] } else v to null
        val name = cacheKey(base(run, step, v) + v) + ".grib"
        val f = File(cacheDir, "ecmwf/$name")
        val bytes = cachedGrib(f) {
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

    suspend fun load(layer: MapLayer, hours: Int, progress: (Int, Int) -> Unit): GridData = coroutineScope {
        val sp = spec(layer)
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        // corse 00 e 12 UTC; i file a 0,1° sono completi circa 10 ore dopo
        var cand = now.minusHours(10).withMinute(0).withSecond(0).withNano(0)
        cand = cand.withHour(cand.hour / 12 * 12)
        var lastError: Exception? = null
        repeat(3) {
            val run = cand
            cand = cand.minusHours(12)
            try {
                val elapsed = (Duration.between(run, now).toMinutes() / 60).toInt().coerceAtLeast(0)
                val first = elapsed / 3 * 3
                val steps = ArrayList<Int>()
                var s = first
                while (s <= (first + hours).coerceAtMost(144)) { steps += s; s += 3 }
                if (steps.size < 2) steps += first + 3
                withContext(Dispatchers.IO) { index(run, steps.last(), sp.vars[0]) } ?: throw IOException("Corsa non ancora disponibile")
                val need = (if (sp.accumulated && first > 0) listOf(first - 3) + steps else steps).distinct()
                val total = need.size * sp.vars.size
                var done = 0
                val out = HashMap<String, Grib.Field>()
                val jobs = sp.vars.indices.flatMap { vi -> need.map { vi to it } }
                for (chunk in jobs.chunked(4)) {
                    chunk.map { (vi, st) ->
                        async(Dispatchers.IO) {
                            val f = field(run, st, sp.vars[vi])
                            synchronized(out) { if (f != null) out["$vi/$st"] = f; done++ }
                            progress(done, total)
                        }
                    }.awaitAll()
                }
                val ok = steps.filter { st ->
                    sp.vars.indices.all { out.containsKey("$it/$st") } &&
                        (!sp.accumulated || st == 0 || out.containsKey("0/${st - 3}"))
                }
                if (ok.isEmpty()) throw IOException("Dati ECMWF non disponibili")
                withContext(Dispatchers.IO) {
                    val keep = sp.vars.flatMap { v -> need.map { st -> (base(run, st, v) + v).hashCode().toLong().and(0xffffffffL).toString(16) + ".grib" } }.toSet()
                    File(cacheDir, "ecmwf").listFiles()?.forEach { if (it.name !in keep) it.delete() }
                }
                val g0 = out["0/${ok.first()}"]!!
                val grid = RegGrid(g0.ni, g0.nj, g0.south, g0.west, g0.dlat, g0.dlon)
                val data = withContext(Dispatchers.Default) {
                    fun f(vi: Int, st: Int) = out["$vi/$st"]!!.values
                    val runId = run.format(DateTimeFormatter.ofPattern("yyyyMMddHH"))
                    val times = ok.map { localTime(run.plusHours(it.toLong())) }
                    when {
                        sp.accumulated -> GridData(runId, times, grid, ok.map { st ->
                            val res = FloatArray(grid.ni * grid.nj)
                            if (st > 0) {
                                val a = f(0, st); val p = f(0, st - 3)
                                for (i in res.indices) res[i] = (sp.tf(a[i] - p[i]) / 3f).coerceAtLeast(0f)
                            }
                            res
                        })
                        layer == MapLayer.WIND -> GridData(runId, times, grid, emptyList(),
                            ok.map { st -> f(0, st).let { a -> FloatArray(a.size) { sp.tf(a[it]) } } },
                            ok.map { st -> f(1, st).let { a -> FloatArray(a.size) { sp.tf(a[it]) } } })
                        else -> GridData(runId, times, grid, ok.map { st -> f(0, st).let { a -> FloatArray(a.size) { sp.tf(a[it]) } } })
                    }
                }
                return@coroutineScope data
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw lastError ?: IOException("ECMWF non disponibile")
    }
}
