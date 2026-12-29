package com.marco.mlmeteo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.pow

/**
 * Multimodello della mappa: pioggia delle prossime 6 ore, ogni quarto d'ora, su Italia, mari vicini,
 * Tunisia e costa libica. Unisce ICON-2I e WRF (ItaliaMeteo), ICON-EU e, al Nord, ICON-D2 (DWD), ed ECMWF HD.
 * Il calcolo dei picchi e del movimento è in [RainBlend].
 */
object MultiMap {
    const val HOURS = 6
    private const val STEP_MIN = 15L

    /** Quanto conta ogni modello, prima di guardare quanto è fresca la sua corsa. */
    private val base = linkedMapOf("icon2i" to 3.0, "wrf" to 2.5, "icond2" to 2.5, "ecmwf" to 2.0, "iconeu" to 1.5)

    /** Griglia comune (circa 2,7 km). */
    val grid = RegGrid(535, 665, 31.0, 5.0, 0.025, 0.03)

    fun contains(lat: Double, lon: Double) = lat in grid.south..grid.north && lon in grid.west..grid.east

    /** [stepH] = ore tra un passo e l'altro (ECMWF ogni 3 ore: il valore vale per le ore prima del passo). */
    internal class Member(val id: String, val run: String, val times: List<LocalDateTime>, val stepH: Long, val sample: (Int, Double, Double) -> Float)

    private fun gridMember(id: String, d: GridData, stepH: Long = 1) =
        Member(id, d.run, d.times, stepH) { k, lat, lon -> d.values.getOrNull(k)?.let { d.grid.sample(it, lat, lon) } ?: Float.NaN }

    /** Modelli usati davvero nell'ultima media (quelli che hanno risposto). */
    @Volatile var lastUsed: List<String> = emptyList()
    @Volatile var lastMissing: List<String> = emptyList()
    /** Se nell'ultima mappa il movimento della pioggia ha superato la verifica. */
    @Volatile var lastMoved = false

    private fun nameOf(id: String) = when (id) { "icon2i" -> "ICON-2I"; "wrf" -> "WRF"; "ecmwf" -> "ECMWF"; "icond2" -> "ICON-D2"; else -> "ICON-EU" }

    /** Scarica insieme i modelli; ICON-D2 solo per le località che copre, per non sprecare dati. */
    internal suspend fun gather(ids: List<String>, progress: (Int, Int) -> Unit): List<Member> = coroutineScope {
        var done = 0
        progress(0, ids.size)
        val h = HOURS + 1
        val results = ids.map { id ->
            async(Dispatchers.IO) {
                val m = try {
                    when (id) {
                        "wrf" -> Wrf.load(MapLayer.RAIN, h) { _, _ -> }.let { d ->
                            Member(id, d.run, d.times, 1) { k, lat, lon -> d.values.getOrNull(k)?.let { Wrf.sampleAt(it, lat, lon) } ?: Float.NaN }
                        }
                        "ecmwf" -> gridMember(id, Ecmwf.load(MapLayer.RAIN, h + 3) { _, _ -> }, stepH = 3)
                        "icon2i" -> gridMember(id, Icon2i.load(MapLayer.RAIN, h) { _, _ -> })
                        "icond2" -> gridMember(id, IconD2.m.load(MapLayer.RAIN, h) { _, _ -> })
                        else -> gridMember(id, IconEu.m.load(MapLayer.RAIN, h) { _, _ -> })
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) { null }
                synchronized(this@MultiMap) { done++ }
                progress(done, ids.size)
                id to m
            }
        }.awaitAll()
        lastUsed = results.filter { it.second != null }.map { nameOf(it.first) }
        lastMissing = results.filter { it.second == null }.map { nameOf(it.first) }
        results.mapNotNull { it.second }
    }

    /** Peso di un modello: una corsa vecchia di 24 ore conta la metà di una appena uscita. */
    private fun weight(m: Member): Float {
        val age = try { Duration.between(Meteohub.runTime(m.run), ZonedDateTime.now(ZoneOffset.UTC)).toMinutes() / 60.0 } catch (e: Exception) { 12.0 }
        return (base.getValue(m.id) * 0.5.pow(age.coerceAtLeast(0.0) / 24)).toFloat()
    }

    /** Ai bordi dell'area di un modello il suo peso sfuma: niente righe dritte sulla mappa. */
    private fun edge(id: String, lat: Double, lon: Double): Float {
        val d = when (id) {
            "icon2i" -> minOf(lat - 33.7, 48.9 - lat, lon - 3.0, 22.0 - lon)
            "wrf" -> minOf(lat - 32.0, 47.5 - lat, lon - 2.0, 22.0 - lon)
            "icond2" -> minOf(lat - 43.4, 20.0 - lon)
            else -> 1.0
        }
        return d.coerceIn(0.02, 1.0).toFloat()
    }

    /** I valori di un modello sulla griglia comune, per l'ora che finisce in [t]; null se quell'ora manca. */
    internal fun field(m: Member, t: LocalDateTime): FloatArray? {
        val k = if (m.stepH == 1L) m.times.indexOfFirst { it.truncatedTo(ChronoUnit.HOURS) == t }
            // passo che contiene quest'ora (intensità media delle 3 ore prima del passo)
            else m.times.indexOfFirst { val x = it.truncatedTo(ChronoUnit.HOURS); !x.isBefore(t) && x.isBefore(t.plusHours(m.stepH)) }
        if (k < 0) return null
        return FloatArray(grid.ni * grid.nj) { m.sample(k, grid.south + it / grid.ni * grid.dlat, grid.west + it % grid.ni * grid.dlon) }
    }

    /** Media pesata dei modelli per l'ora che finisce in [t]; con [realistic] tiene i picchi e i bordi dei rovesci. */
    internal fun blend(members: List<Member>, t: LocalDateTime, realistic: Boolean = true): FloatArray? {
        val used = members.mapNotNull { m -> field(m, t)?.let { m to it } }
        if (used.isEmpty()) return null
        val fields = used.map { it.second }
        val weights = used.map { (m, _) ->
            val base = weight(m)
            FloatArray(grid.ni * grid.nj) { base * edge(m.id, grid.south + it / grid.ni * grid.dlat, grid.west + it % grid.ni * grid.dlon) }
        }
        val mean = FloatArray(grid.ni * grid.nj) { p ->
            var sum = 0f; var ws = 0f
            for (k in fields.indices) { val v = fields[k][p]; if (!v.isNaN()) { sum += v * weights[k][p]; ws += weights[k][p] } }
            if (ws > 0) sum / ws else Float.NaN
        }
        return if (realistic) RainBlend(grid.ni, grid.nj).realistic(mean, fields, weights) else mean
    }

    suspend fun load(progress: (Int, Int) -> Unit): HiRes {
        val place = currentPlace()
        val ids = base.keys.filter { it != "icond2" || place == null || IconD2.m.contains(place.lat, place.lon) }
        val members = gather(ids, progress)
        if (members.isEmpty()) throw IOException("Nessun modello disponibile")
        val hour = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS)
        val calc = RainBlend(grid.ni, grid.nj)
        return withContext(Dispatchers.Default) {
            // il valore di un'ora è la media di quell'ora: vale per il suo centro, mezz'ora prima della fine
            val maps = (0..HOURS + 1).map { hour.plusHours(it.toLong()) }.mapNotNull { t -> blend(members, t)?.let { t.minusMinutes(30) to it } }
            if (maps.isEmpty()) throw IOException("Dati non disponibili")
            val rain = maps.map { it.second }
            val move = calc.checked(rain, calc.motion(rain))
            lastMoved = move != null
            val now = LocalDateTime.now()
            val start = hour.plusMinutes(now.minute / STEP_MIN * STEP_MIN)
            val times = (0..HOURS * 60 / STEP_MIN).map { start.plusMinutes(it * STEP_MIN) }
                .filter { !it.isBefore(maps.first().first) && !it.isAfter(maps.last().first) }
            if (times.isEmpty()) throw IOException("Dati non disponibili")
            fun at(t: LocalDateTime): FloatArray {
                val i = maps.indexOfLast { !it.first.isAfter(t) }.coerceIn(0, (maps.size - 2).coerceAtLeast(0))
                val a = maps[i]; val b = maps.getOrNull(i + 1) ?: return a.second
                val s = Duration.between(a.first, t).toMinutes().toFloat() / Duration.between(a.first, b.first).toMinutes()
                return calc.between(a.second, b.second, move, s)
            }
            val runId = ZonedDateTime.now(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("yyyyMMddHH"))
            HiRes(runId, times, grid.north, grid.south, grid.west, grid.east, wind = null, render = { k, layer ->
                times.getOrNull(k)?.let { t -> val v = at(t); grid.render(layer, 800) { lat, lon -> grid.sample(v, lat, lon) } }
            })
        }
    }
}
