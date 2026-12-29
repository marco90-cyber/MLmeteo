package com.marco.mlmeteo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * GFS (NOAA) a 0,25° scaricato direttamente dai server NOMADS, solo l'area dell'Europa
 * e del Mediterraneo. La griglia completa viene interpolata in modo morbido sulla mappa,
 * come le cartine "HD" dei siti meteo. Ora per ora fino a 24 ore, poi ogni 3 ore.
 */
object Gfs {
    const val SOUTH = 30.0
    const val NORTH = 55.0
    const val WEST = -15.0
    const val EAST = 40.0
    private const val STEP = 0.25
    private val NI = ((EAST - WEST) / STEP).roundToInt() + 1
    private val NJ = ((NORTH - SOUTH) / STEP).roundToInt() + 1

    val layers = listOf(MapLayer.RAIN, MapLayer.TEMP, MapLayer.WIND, MapLayer.GUST, MapLayer.CLOUD,
        MapLayer.CLOUD_LOW, MapLayer.CLOUD_MID, MapLayer.CLOUD_HIGH, MapLayer.VIS,
        MapLayer.PRESSURE, MapLayer.CAPE, MapLayer.T850, MapLayer.FREEZING, MapLayer.SNOW_DEPTH)

    fun contains(lat: Double, lon: Double) = lat in SOUTH..NORTH && lon in WEST..EAST

    /** Variabile e livello nei nomi usati da NOMADS ("TMP@850_mb"). */
    private fun spec(layer: MapLayer): Spec = when (layer) {
        MapLayer.RAIN -> Spec(listOf("PRATE@surface")) { it * 3600f }
        MapLayer.TEMP -> Spec(listOf("TMP@2_m_above_ground")) { it - 273.15f }
        MapLayer.WIND -> Spec(listOf("UGRD@10_m_above_ground", "VGRD@10_m_above_ground")) { it * 3.6f }
        MapLayer.GUST -> Spec(listOf("GUST@surface")) { it * 3.6f }
        MapLayer.CLOUD -> Spec(listOf("TCDC@entire_atmosphere"))
        MapLayer.VIS -> Spec(listOf("VIS@surface")) { it / 1000f }
        MapLayer.CLOUD_LOW -> Spec(listOf("LCDC@low_cloud_layer"))
        MapLayer.CLOUD_MID -> Spec(listOf("MCDC@middle_cloud_layer"))
        MapLayer.CLOUD_HIGH -> Spec(listOf("HCDC@high_cloud_layer"))
        MapLayer.PRESSURE -> Spec(listOf("PRMSL@mean_sea_level")) { it / 100f }
        MapLayer.CAPE -> Spec(listOf("CAPE@surface"))
        MapLayer.T850 -> Spec(listOf("TMP@850_mb")) { it - 273.15f }
        MapLayer.FREEZING -> Spec(listOf("HGT@0C_isotherm"))
        MapLayer.SNOW_DEPTH -> Spec(listOf("SNOD@surface")) { it * 100f }
        else -> throw IOException("Strato non disponibile con GFS")
    }

    private fun url(run: ZonedDateTime, step: Int, v: String): String {
        val (variable, level) = v.split('@')
        val d = run.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        val h = run.format(DateTimeFormatter.ofPattern("HH"))
        return "https://nomads.ncep.noaa.gov/cgi-bin/filter_gfs_0p25_1hr.pl?dir=%2Fgfs.$d%2F$h%2Fatmos" +
            "&file=gfs.t${h}z.pgrb2.0p25.f${String.format("%03d", step)}&var_$variable=on&lev_$level=on" +
            "&subregion=&toplat=$NORTH&leftlon=$WEST&rightlon=$EAST&bottomlat=$SOUTH"
    }

    private fun key(run: ZonedDateTime, step: Int, v: String) = cacheKey(url(run, step, v)) + ".grib"

    /** Primo messaggio GRIB del file, decodificato. */
    private fun field(run: ZonedDateTime, step: Int, v: String): Grib.Field? {
        val bytes = cachedGrib(File(modelCacheDir, "gfs/" + key(run, step, v))) { Net.getBytes(url(run, step, v), 20000, 30000) } ?: return null
        val values = try { Grib.decode(Grib.first(bytes)).values } catch (e: Exception) { return null }
        return if (values.size == NI * NJ) Grib.Field(NI, NJ, SOUTH, WEST, STEP, STEP, values) else null
    }

    suspend fun load(layer: MapLayer, hours: Int, progress: (Int, Int) -> Unit): GridData {
        val sp = spec(layer)
        val now = ZonedDateTime.now(ZoneOffset.UTC)
        // corse ogni 6 ore, disponibili circa 4 ore dopo
        return firstWorkingRun(lastRuns(now, every = 6, delay = 3, count = 3), "GFS non disponibile") { run ->
            val first = hoursSince(run, now)
            val steps = ArrayList<Int>()
            var s = first
            while (s <= (first + hours).coerceAtMost(120)) {
                steps += s
                s += if (s < first + 24) 1 else 3
            }
            withContext(Dispatchers.IO) { field(run, steps.first(), sp.vars[0]) } ?: throw IOException("Corsa non ancora disponibile")
            loadGrid(run, steps, -1, sp, layer, progress,
                cleanCache = { need -> keepOnly(File(modelCacheDir, "gfs"), sp.vars.flatMap { v -> need.map { key(run, it, v) } }.toSet()) },
            ) { st, v -> field(run, st, v) }
        }
    }
}
