package com.marco.mlmeteo

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Modello ICON-2I di ItaliaMeteo (2,2 km), corsa rapida RUC ogni 3 ore con 24 ore di previsione.
 *
 * I file sono GRIB2 su griglia regolare 761x761 (lat 33,7..48,9 passo 0,02; lon 3..22 passo 0,025),
 * "simple packing" a 16 bit. Un file per variabile contiene un messaggio per ogni ora (0..24):
 * l'app scarica solo i messaggi che servono con richieste HTTP "Range" e li tiene in cache.
 */
object Icon2i {
    private const val BASE = "https://meteohub.agenziaitaliameteo.it/nwp/ICON_2I_RUC"
    private const val NI = 761
    private const val NJ = 761
    private const val LAT0 = 33.7
    private const val DLAT = 0.02
    private const val LON0 = 3.0
    private const val DLON = 0.025
    private val LAT1 = LAT0 + DLAT * (NJ - 1)
    private val LON1 = LON0 + DLON * (NI - 1)

    val layers = listOf(MapLayer.RAIN, MapLayer.TEMP, MapLayer.WIND, MapLayer.GUST, MapLayer.CLOUD,
        MapLayer.CLOUD_LOW, MapLayer.CLOUD_MID, MapLayer.CLOUD_HIGH, MapLayer.SNOW, MapLayer.LPI,
        MapLayer.PRESSURE, MapLayer.CAPE, MapLayer.T850, MapLayer.SNOWLINE, MapLayer.SNOW_DEPTH)

    fun contains(lat: Double, lon: Double) = lat in (LAT0 + 0.3)..(LAT1 - 0.3) && lon in (LON0 + 0.3)..(LON1 - 0.3)

    private val hub = Meteohub(BASE, "ICON-2I", "icon2i", "", 40)

    private fun spec(layer: MapLayer): Spec = when (layer) {
        MapLayer.RAIN -> Spec(listOf("TOT_PREC"), accumulated = true)
        MapLayer.SNOW -> Spec(listOf("SNOW_GSP", "SNOW_CON"), accumulated = true)
        MapLayer.TEMP -> Spec(listOf("T_2M")) { it - 273.15f }
        MapLayer.WIND -> Spec(listOf("U_10M", "V_10M")) { it * 3.6f }
        MapLayer.GUST -> Spec(listOf("VMAX_10M")) { it * 3.6f }
        MapLayer.CLOUD -> Spec(listOf("CLCT"))
        MapLayer.CLOUD_LOW -> Spec(listOf("CLCL"))
        MapLayer.CLOUD_MID -> Spec(listOf("CLCM"))
        MapLayer.CLOUD_HIGH -> Spec(listOf("CLCH"))
        MapLayer.LPI -> Spec(listOf("LPI"))
        MapLayer.PRESSURE -> Spec(listOf("PMSL")) { it / 100f }
        MapLayer.CAPE -> Spec(listOf("CAPE_ML"))
        MapLayer.T850 -> Spec(listOf("T@850")) { it - 273.15f }
        MapLayer.SNOWLINE -> Spec(listOf("SNOWLMT")) { if (it < 0) Float.NaN else it }
        MapLayer.SNOW_DEPTH -> Spec(listOf("H_SNOW")) { it * 100f }
        else -> throw IOException("Strato non disponibile con ICON-2I")
    }

    private fun field(url: String, index: Int): Grib.Field {
        val bytes = hub.messageBytes(url, index) ?: throw IOException("Dato mancante")
        val values = Grib.decode(Grib.first(bytes)).values
        if (values.size != NI * NJ) throw IOException("Griglia ICON-2I non riconosciuta")
        return Grib.Field(NI, NJ, LAT0, LON0, DLAT, DLON, values)
    }

    /**
     * Scarica lo strato per le prossime [hours] ore.
     * Usa l'ultima corsa disponibile; se non è ancora completa passa alla precedente.
     */
    suspend fun load(layer: MapLayer, hours: Int, progress: (Int, Int) -> Unit): GridData {
        val sp = spec(layer)
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        val runs = withContext(Dispatchers.IO) { hub.runs() }.take(3)
        return firstWorkingRun(runs, "ICON-2I non disponibile") { run ->
            val urls = withContext(Dispatchers.IO) { hub.fileUrls(run, sp.vars) }
            val start = Meteohub.runTime(run)
            val first = hoursSince(start, now)
            loadGrid(start, hub.steps(run, urls.values, first, hours), first - 1, sp, layer, progress,
                cleanCache = { hub.cleanCache(urls.values.toSet()) },
            ) { st, v -> field(urls.getValue(v), st) }
        }
    }

    // ------------------------------------------------------------------ disegno

    /** Altezza dell'immagine in Web Mercator (larghezza = NI). */
    private val H: Int by lazy {
        val dx = lonToX(LON1) - lonToX(LON0)
        val dy = latToY(LAT0) - latToY(LAT1)
        (NI * dy / dx).roundToInt()
    }

    private val rowMap: IntArray by lazy {
        val y0 = latToY(LAT1); val y1 = latToY(LAT0)
        IntArray(H) { j ->
            val lat = yToLat(y0 + (j + 0.5) / H * (y1 - y0))
            ((lat - LAT0) / DLAT).roundToInt().coerceIn(0, NJ - 1)
        }
    }

    /** Immagine dell'ora [k]; per il vento la velocità si calcola da u e v. */
    fun renderStep(d: GridData, k: Int, layer: MapLayer): ImageBitmap? {
        if (layer == MapLayer.WIND) {
            val u = d.u?.getOrNull(k) ?: return null
            val v = d.v?.getOrNull(k) ?: return null
            return render(FloatArray(u.size) { sqrt(u[it] * u[it] + v[it] * v[it]) }, layer)
        }
        return render(d.values.getOrNull(k) ?: return null, layer)
    }

    private fun render(values: FloatArray, layer: MapLayer): ImageBitmap {
        val rows = rowMap
        val out = FloatArray(NI * H)
        for (j in 0 until H) System.arraycopy(values, rows[j] * NI, out, j * NI, NI)
        return Paint.bitmap(out, NI, H, layer)
    }

    fun toHiRes(d: GridData, layer: MapLayer) = HiRes(d.run, d.times,
        LAT1 + DLAT / 2, LAT0 - DLAT / 2, LON0 - DLON / 2, LON1 + DLON / 2,
        render = { k, l -> renderStep(d, k, l) }, wind = d.windFn(layer))
}

/** Colore del valore [v] in una scala di (valore, colore), sfumato tra una tacca e l'altra. */
fun colorAt(v: Double, stops: List<Pair<Double, Color>>): Color {
    if (v <= stops.first().first) return stops.first().second
    for (i in 1 until stops.size) {
        val (a, ca) = stops[i - 1]
        val (b, cb) = stops[i]
        if (v <= b) return lerp(ca, cb, ((v - a) / (b - a)).toFloat())
    }
    return stops.last().second
}
