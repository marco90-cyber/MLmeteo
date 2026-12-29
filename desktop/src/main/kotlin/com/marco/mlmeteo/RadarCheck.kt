package com.marco.mlmeteo

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlin.math.roundToInt

/** Il vecchio metodo, tenuto solo per il confronto. */
private object OldNowcast {
    /**
     * Stima il movimento della pioggia tra il penultimo frame (20 min prima) e l'ultimo
     * confrontando blocchi, poi sposta l'ultimo frame in avanti di 10..60 minuti.
     */
    fun nowcast(frames: List<DpcRadar.Frame>, stepMin: Int, maxMin: Int): List<DpcRadar.Frame> {
        if (frames.size < 3) return emptyList()
        val now = frames.last()
        val prev = frames[frames.size - 3] // 20 minuti prima
        val gapMin = ((now.time - prev.time) / 60_000.0).coerceAtLeast(1.0)
        val W = DpcRadar.W; val h = DpcRadar.H
        // griglia ridotta 4x (valore massimo nel blocco)
        val f = 4
        val dw = W / f; val dh = h / f
        fun down(q: ByteArray): IntArray {
            val d = IntArray(dw * dh)
            for (y in 0 until dh) for (x in 0 until dw) {
                var mx = 0
                for (yy in 0 until f) for (xx in 0 until f) {
                    val v = q[(y * f + yy) * W + x * f + xx].toInt() and 0xFF
                    if (v != 255 && v > mx) mx = v
                }
                d[y * dw + x] = mx
            }
            return d
        }
        val a = down(prev.q)
        val b = down(now.q)
        val bs = 12
        val step = 6
        val r = 6
        val bx = (dw - bs) / step + 1
        val by = (dh - bs) / step + 1
        val vx = DoubleArray(bx * by) { Double.NaN }
        val vy = DoubleArray(bx * by) { Double.NaN }
        val goodX = ArrayList<Double>(); val goodY = ArrayList<Double>()
        for (j in 0 until by) for (i in 0 until bx) {
            val ox = i * step; val oy = j * step
            var wet = 0
            for (y in 0 until bs) for (x in 0 until bs) if (b[(oy + y) * dw + ox + x] > 20) wet++
            if (wet < bs * bs / 10) continue
            var best = Long.MAX_VALUE; var bdx = 0; var bdy = 0
            for (dy in -r..r) for (dx in -r..r) {
                var cost = 0L
                for (y in 0 until bs) {
                    val sy = oy + y - dy
                    for (x in 0 until bs) {
                        val sx = ox + x - dx
                        val pv = if (sx in 0 until dw && sy in 0 until dh) a[sy * dw + sx] else 0
                        cost += abs(b[(oy + y) * dw + ox + x] - pv)
                    }
                    if (cost >= best) break
                }
                if (cost < best || (cost == best && dx * dx + dy * dy < bdx * bdx + bdy * bdy)) { best = cost; bdx = dx; bdy = dy }
            }
            vx[j * bx + i] = bdx.toDouble(); vy[j * bx + i] = bdy.toDouble()
            goodX += bdx.toDouble(); goodY += bdy.toDouble()
        }
        if (goodX.isEmpty()) return emptyList()
        val medX = goodX.sorted()[goodX.size / 2]
        val medY = goodY.sorted()[goodY.size / 2]
        // riempi i buchi con la mediana e leviga (media 3x3)
        val fx = DoubleArray(vx.size) { if (vx[it].isNaN()) medX else vx[it] }
        val fy = DoubleArray(vy.size) { if (vy[it].isNaN()) medY else vy[it] }
        val sx = DoubleArray(fx.size); val sy = DoubleArray(fy.size)
        for (j in 0 until by) for (i in 0 until bx) {
            var tx = 0.0; var ty = 0.0; var nn = 0
            for (jj in (j - 1)..(j + 1)) for (ii in (i - 1)..(i + 1)) {
                if (ii in 0 until bx && jj in 0 until by) { tx += fx[jj * bx + ii]; ty += fy[jj * bx + ii]; nn++ }
            }
            sx[j * bx + i] = tx / nn; sy[j * bx + i] = ty / nn
        }
        // velocità per pixel (pixel pieni per minuto), interpolando i centri dei blocchi
        fun field(px: Int, py: Int, arr: DoubleArray): Double {
            val gx = ((px.toDouble() / f - bs / 2.0) / step).coerceIn(0.0, (bx - 1).toDouble())
            val gy = ((py.toDouble() / f - bs / 2.0) / step).coerceIn(0.0, (by - 1).toDouble())
            val i0 = gx.toInt().coerceAtMost(bx - 2).coerceAtLeast(0); val j0 = gy.toInt().coerceAtMost(by - 2).coerceAtLeast(0)
            val i1 = (i0 + 1).coerceAtMost(bx - 1); val j1 = (j0 + 1).coerceAtMost(by - 1)
            val tx = (gx - i0).coerceIn(0.0, 1.0); val ty = (gy - j0).coerceIn(0.0, 1.0)
            val top = arr[j0 * bx + i0] * (1 - tx) + arr[j0 * bx + i1] * tx
            val bot = arr[j1 * bx + i0] * (1 - tx) + arr[j1 * bx + i1] * tx
            return (top * (1 - ty) + bot * ty) * f / gapMin
        }
        // campo a risoluzione ridotta per velocità
        val cw = W / 8; val ch = h / 8
        val cvx = FloatArray(cw * ch); val cvy = FloatArray(cw * ch)
        for (y in 0 until ch) for (x in 0 until cw) {
            cvx[y * cw + x] = field(x * 8 + 4, y * 8 + 4, sx).toFloat()
            cvy[y * cw + x] = field(x * 8 + 4, y * 8 + 4, sy).toFloat()
        }
        val out = ArrayList<DpcRadar.Frame>()
        for (k in 1..(maxMin / stepMin)) {
            val lead = k * stepMin
            val q = ByteArray(W * h)
            for (y in 0 until h) {
                val cy = (y / 8).coerceAtMost(ch - 1)
                for (x in 0 until W) {
                    val cx = (x / 8).coerceAtMost(cw - 1)
                    val srcX = (x - cvx[cy * cw + cx] * lead).roundToInt()
                    val srcY = (y - cvy[cy * cw + cx] * lead).roundToInt()
                    q[y * W + x] = if (srcX in 0 until W && srcY in 0 until h) {
                        val v = now.q[srcY * W + srcX]
                        // fuori dalla copertura radar di oggi: lascia la copertura del frame attuale
                        if (v == DpcRadar.NODATA) now.q[y * W + x].let { if (it == DpcRadar.NODATA) DpcRadar.NODATA else 0 } else v
                    } else now.q[y * W + x].let { if (it == DpcRadar.NODATA) DpcRadar.NODATA else 0 }
                }
            }
            out += DpcRadar.Frame(now.time + lead * 60_000L, q, true)
        }
        return out
    }
}

/** Misura il radar previsto sul passato: prevede da un istante già trascorso e confronta con la pioggia caduta davvero. */
object RadarCheck {
    private val leads = listOf(10, 30, 60, 90, 120)
    private class Score { val hit = LongArray(4); val any = LongArray(4); var err = 0.0; var n = 0L }
    // 0,5 e 2 mm/h
    private val limits = intArrayOf(21, 57)

    private suspend fun series(end: Long, from: Int, to: Int): List<DpcRadar.Frame> = coroutineScope {
        (from..to step 10).chunked(3).flatMap { c -> c.map { m -> async { DpcRadar.frameAt(end + m * 60_000L) } }.awaitAll() }.filterNotNull()
    }

    suspend fun run(): Unit = coroutineScope {
        val last = DpcRadar.lastTime()
        val scores = LinkedHashMap<String, Map<Int, Score>>()
        try { println("RADAR carica " + DpcRadar.load { _, _ -> }.size) } catch (e: Throwable) { println("RADAR carica $e") }
        println("RADAR archivio " + listOf(0, 60, 130, 180, 360, 720, 1440, 2160, 2880, 4320, 7200, 10080, 20160, 43200).map { m ->
            async { val f = DpcRadar.frameAt(last - m * 60_000L); "-${m / 60}h=" + if (f == null) "manca" else "%.2f%%".format(f.q.count { (it.toInt() and 0xFF) in 21..254 } * 100.0 / f.q.count { it != DpcRadar.NODATA }.coerceAtLeast(1)) }
        }.awaitAll().joinToString(" "))
        var cases = 0
        var n = 0
        while (cases < 14 && n < 90) {
            val end = last - (130 + n++ * 180) * 60_000L
            val probe = DpcRadar.frameAt(end) ?: continue
            val valid = probe.q.count { it != DpcRadar.NODATA }
            val wet = probe.q.count { val v = it.toInt() and 0xFF; v in 21..254 } * 100.0 / valid.coerceAtLeast(1)
            if (wet < 1.5) continue
            val past = series(end, -60, 0)
            val truth = series(end, 10, 120).associateBy { ((it.time - end) / 60_000).toInt() }
            if (past.size < 6 || truth.size < 10) { println("RADAR salto n=$n past=${past.size} dopo=${truth.size}"); continue }
            cases++
            println("RADAR caso ${java.time.Instant.ofEpochMilli(end)} pioggia=${"%.1f".format(wet)}%")
            val img = past.map { Nowcast.Image(it.time, it.q) }
            fun add(name: String, t: Map<Int, ByteArray>) {
                val sc = scores.getOrPut(name) { leads.associateWith { Score() } }
                for (l in leads) {
                    val f = t[l] ?: continue; val o = truth[l]?.q ?: continue; val s = sc.getValue(l)
                    for (i in o.indices) {
                        val x = f[i].toInt() and 0xFF; val y = o[i].toInt() and 0xFF
                        if (x == 255 || y == 255) continue
                        for (k in limits.indices) { val a = x >= limits[k]; val b = y >= limits[k]; if (a && b) s.hit[k]++; if (a || b) s.any[k]++ }
                        if (x >= 5 || y >= 5) { s.err += abs(x - y); s.n++ }
                    }
                }
            }
            add("fermo", leads.associateWith { past.last().q })
            add("vecchio", OldNowcast.nowcast(past, 10, 120).associate { ((it.time - end) / 60_000).toInt() to it.q })
            val variants = linkedMapOf(
                "b0" to Nowcast.Params(blur = 0.0), "b2" to Nowcast.Params(blur = 2.0), "b4" to Nowcast.Params(blur = 4.0), "b7" to Nowcast.Params(blur = 7.0),
                "b4 t.3" to Nowcast.Params(blur = 4.0, trend = 0.3), "b4 t.7" to Nowcast.Params(blur = 4.0, trend = 0.7),
                "b4 r1.3" to Nowcast.Params(blur = 4.0, reach = 1.3), "b4 r3.5" to Nowcast.Params(blur = 4.0, reach = 3.5),
            )
            for ((k, p) in variants) add(k, Nowcast(DpcRadar.W, DpcRadar.H, p).forecast(img, 10, 120).associate { ((it.time - end) / 60_000).toInt() to it.q })
        }
        println("RADAR casi=$cases su $n istanti (min | CSI 0,5 mm/h | CSI 2 mm/h | errore)")
        for ((name, m) in scores) println("RADAR %-9s ".format(name) + leads.joinToString("  ") { l ->
            val s = m.getValue(l); "$l: %.3f %.3f %.1f".format(s.hit[0].toDouble() / s.any[0].coerceAtLeast(1), s.hit[1].toDouble() / s.any[1].coerceAtLeast(1), s.err / s.n.coerceAtLeast(1))
        })
    }
}
