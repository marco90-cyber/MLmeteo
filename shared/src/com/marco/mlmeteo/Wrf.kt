package com.marco.mlmeteo

import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Modello WRF di ItaliaMeteo: 1,5 km sull'Italia, corse alle 00 e 12 UTC, 72 ore ora per ora.
 *
 * GRIB2 su proiezione conica conforme di Lambert (1399x1399), compressione "complex packing
 * con differenze spaziali" (template 5.3). L'app riproietta ogni campo su una griglia Web Mercator
 * più piccola e lo salva a 16 bit (valore x10) per occupare poca memoria.
 */
object Wrf {
    private const val BASE = "https://meteohub.agenziaitaliameteo.it/nwp/WRF"

    // Griglia di uscita (Web Mercator)
    private const val NORTH = 49.5
    private const val SOUTH = 30.5
    private const val WEST = -1.0
    private const val EAST = 25.5
    private const val W = 900
    private val H: Int by lazy {
        val dx = lonToX(EAST) - lonToX(WEST)
        val dy = latToY(SOUTH) - latToY(NORTH)
        (W * dy / dx).roundToInt()
    }
    private const val NODATA: Short = Short.MIN_VALUE

    fun contains(lat: Double, lon: Double) = lat in 32.0..47.5 && lon in 2.0..22.0

    class Data(
        val run: String,
        val times: List<LocalDateTime>,
        val values: List<ShortArray>,
        val u: List<ShortArray>? = null,
        val v: List<ShortArray>? = null,
    )

    private val hub = Meteohub(BASE, "WRF", "wrf", "w", 80)

    // ------------------------------------------------------------------ GRIB2

    private class Grid(
        val nx: Int, val ny: Int, val la1: Double, val lo1: Double, val lad: Double, val lov: Double,
        val dx: Double, val dy: Double, val latin1: Double, val latin2: Double,
    )

    private class Decoded(val grid: Grid, val values: FloatArray)

    /** Griglia di Lambert del WRF; i valori li spacchetta il lettore GRIB comune. */
    private fun decode(b: ByteArray): Decoded {
        val sec = Grib.sections(b)
        val (p3, _) = sec[3] ?: throw IOException("GRIB senza griglia")
        fun u(pos: Int, n: Int) = Grib.uint(b, pos, n)
        fun o(k: Int) = p3 + k - 1
        if (u(o(13), 2).toInt() != 30) throw IOException("Griglia WRF non riconosciuta")
        val grid = Grid(
            nx = u(o(31), 4).toInt(), ny = u(o(35), 4).toInt(),
            la1 = Grib.smag(u(o(39), 4), 4) / 1e6, lo1 = u(o(43), 4) / 1e6,
            lad = Grib.smag(u(o(48), 4), 4) / 1e6, lov = u(o(52), 4) / 1e6,
            dx = u(o(56), 4) / 1e3, dy = u(o(60), 4) / 1e3,
            latin1 = Grib.smag(u(o(66), 4), 4) / 1e6, latin2 = Grib.smag(u(o(70), 4), 4) / 1e6,
        )
        val packed = Grib.unpack(b, sec)
        val (p7, l7) = sec[7] ?: throw IOException("GRIB senza dati")
        if (packed.endBit > (p7 + l7).toLong() * 8 + 8) throw IOException("Dati WRF incompleti")
        val out = FloatArray(grid.nx * grid.ny)
        for (i in 0 until packed.size.coerceAtMost(out.size)) out[i] = packed.value(i)
        return Decoded(grid, out)
    }

    // ------------------------------------------------------------------ proiezione

    @Volatile private var mapping: IntArray? = null

    /** Indice nel campo WRF per ogni pixel della griglia di uscita (o -1). */
    private fun mappingFor(g: Grid): IntArray {
        mapping?.let { return it }
        val rr = 6371229.0
        val phi1 = Math.toRadians(g.latin1)
        val phi2 = Math.toRadians(g.latin2)
        val phi0 = Math.toRadians(g.lad)
        val l0 = Math.toRadians(g.lov)
        val n = if (abs(g.latin1 - g.latin2) > 1e-6)
            ln(cos(phi1) / cos(phi2)) / ln(tan(PI / 4 + phi2 / 2) / tan(PI / 4 + phi1 / 2)) else sin(phi1)
        val f = cos(phi1) * tan(PI / 4 + phi1 / 2).pow(n) / n
        fun rho(p: Double) = rr * f / tan(PI / 4 + p / 2).pow(n)
        val r0 = rho(phi0)
        fun fwd(latDeg: Double, lonDeg: Double): Pair<Double, Double> {
            val r = rho(Math.toRadians(latDeg))
            var dl = Math.toRadians(lonDeg) - l0
            dl = ((dl + PI) % (2 * PI) + 2 * PI) % (2 * PI) - PI
            val th = n * dl
            return r * sin(th) to r0 - r * cos(th)
        }
        val (x0, y0) = fwd(g.la1, g.lo1)
        val h = H
        val out = IntArray(W * h)
        val my0 = latToY(NORTH); val my1 = latToY(SOUTH)
        val mx0 = lonToX(WEST); val mx1 = lonToX(EAST)
        for (j in 0 until h) {
            val lat = yToLat(my0 + (j + 0.5) / h * (my1 - my0))
            for (i in 0 until W) {
                val lon = xToLon(mx0 + (i + 0.5) / W * (mx1 - mx0))
                val (x, y) = fwd(lat, lon)
                val gi = ((x - x0) / g.dx).roundToInt()
                val gj = ((y - y0) / g.dy).roundToInt()
                out[j * W + i] = if (gi in 0 until g.nx && gj in 0 until g.ny) gj * g.nx + gi else -1
            }
        }
        mapping = out
        return out
    }

    private fun project(dec: Decoded, transform: (Float) -> Float): ShortArray {
        val map = mappingFor(dec.grid)
        val v = dec.values
        return ShortArray(map.size) { p ->
            val idx = map[p]
            if (idx < 0) NODATA else (transform(v[idx]) * 10).roundToInt().coerceIn(-32000, 32000).toShort()
        }
    }

    // ------------------------------------------------------------------ caricamento

    val layers = listOf(MapLayer.RAIN, MapLayer.TEMP, MapLayer.WIND, MapLayer.GUST, MapLayer.CLOUD, MapLayer.VIS,
        MapLayer.PRESSURE, MapLayer.CAPE, MapLayer.T850)

    private fun spec(layer: MapLayer): Spec = when (layer) {
        MapLayer.RAIN -> Spec(listOf("tp"), accumulated = true)
        MapLayer.TEMP -> Spec(listOf("2t")) { it - 273.15f }
        MapLayer.WIND -> Spec(listOf("10u", "10v")) { it * 3.6f }
        MapLayer.GUST -> Spec(listOf("gust")) { it * 3.6f }
        MapLayer.CLOUD -> Spec(listOf("tcc"))
        MapLayer.VIS -> Spec(listOf("vis")) { it / 1000f }
        MapLayer.PRESSURE -> Spec(listOf("prmsl")) { it / 100f }
        MapLayer.CAPE -> Spec(listOf("cape"))
        MapLayer.T850 -> Spec(listOf("t@850")) { it - 273.15f }
        else -> throw IOException("Strato non disponibile con WRF")
    }

    suspend fun load(layer: MapLayer, hours: Int, progress: (Int, Int) -> Unit): Data {
        val sp = spec(layer)
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        val runs = withContext(Dispatchers.IO) { hub.runs() }.take(2)
        return firstWorkingRun(runs, "WRF non disponibile") { run ->
            val urls = withContext(Dispatchers.IO) { hub.fileUrls(run, sp.vars) }
            val start = Meteohub.runTime(run)
            val first = hoursSince(start, now)
            val steps = hub.steps(run, urls.values, first, hours)
            val need = if (sp.accumulated && first > 0) listOf(first - 1) + steps else steps
            // si riproietta subito ogni campo: quello intero occupa troppa memoria
            val fields = downloadSteps(sp.vars.size, need, progress, parallel = 3) { v, st ->
                val bytes = hub.messageBytes(urls.getValue(sp.vars[v]), st) ?: throw IOException("Dato mancante")
                withContext(Dispatchers.Default) { project(decode(bytes), sp.tf ?: { it }) }
            }
            withContext(Dispatchers.IO) { hub.cleanCache(urls.values.toSet()) }
            val times = steps.map { start.plusHours(it.toLong()).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime() }
            fun all(v: Int) = steps.map { fields.getValue(v to it) }
            when (layer) {
                MapLayer.RAIN -> Data(run, times, withContext(Dispatchers.Default) { steps.map { hourlyRain(fields, it) } })
                MapLayer.WIND -> Data(run, times, emptyList(), all(0), all(1))
                else -> Data(run, times, all(0))
            }
        }
    }

    /** Pioggia caduta nell'ora [step]: differenza tra due valori cumulati. */
    private fun hourlyRain(fields: Map<Pair<Int, Int>, ShortArray>, step: Int): ShortArray {
        val a = fields.getValue(0 to step)
        val p = fields.getValue(0 to (step - 1).coerceAtLeast(0))
        return ShortArray(a.size) { i -> if (a[i] == NODATA) NODATA else (a[i] - p[i]).coerceAtLeast(0).toShort() }
    }

    // ------------------------------------------------------------------ disegno

    private fun render(d: Data, k: Int, layer: MapLayer): ImageBitmap? {
        val h = H
        val wind = layer == MapLayer.WIND
        val vals = if (wind) null else d.values.getOrNull(k) ?: return null
        val us = if (wind) d.u?.getOrNull(k) ?: return null else null
        val vs = if (wind) d.v?.getOrNull(k) ?: return null else null
        val out = FloatArray(W * h) { p ->
            if (wind) {
                val a = us!![p]; val b = vs!![p]
                if (a == NODATA) Float.NaN else (sqrt((a * a + b * b).toDouble()) / 10.0).toFloat()
            } else {
                val a = vals!![p]
                if (a == NODATA) Float.NaN else a / 10f
            }
        }
        return Paint.bitmap(out, W, h, layer)
    }

    /** Pixel della griglia di uscita più vicino a (lat, lon); -1 se fuori. */
    private fun pixelAt(lat: Double, lon: Double): Int {
        val i = ((lonToX(lon) - lonToX(WEST)) / (lonToX(EAST) - lonToX(WEST)) * W).toInt()
        val j = ((latToY(lat) - latToY(NORTH)) / (latToY(SOUTH) - latToY(NORTH)) * H).toInt()
        return if (i in 0 until W && j in 0 until H) j * W + i else -1
    }

    /** Valore (mm/h, °C…) nel punto; NaN se manca. */
    fun sampleAt(vals: ShortArray, lat: Double, lon: Double): Float {
        val a = vals.getOrElse(pixelAt(lat, lon)) { NODATA }
        return if (a == NODATA) Float.NaN else a / 10f
    }

    /** Vento (u, v in km/h) nel punto. */
    private fun windAt(d: Data, k: Int, lat: Double, lon: Double): Pair<Float, Float>? {
        val p = pixelAt(lat, lon)
        val a = d.u?.getOrNull(k)?.getOrNull(p) ?: return null
        val b = d.v?.getOrNull(k)?.getOrNull(p) ?: return null
        if (a == NODATA) return null
        return a / 10f to b / 10f
    }

    fun toHiRes(d: Data, layer: MapLayer) = HiRes(d.run, d.times, NORTH, SOUTH, WEST, EAST,
        render = { k, l -> render(d, k, l) },
        wind = if (layer == MapLayer.WIND) { k, lat, lon -> windAt(d, k, lat, lon) } else null)
}
