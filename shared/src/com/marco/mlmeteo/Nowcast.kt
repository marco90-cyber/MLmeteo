package com.marco.mlmeteo

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Radar previsto: stima come si muove la pioggia confrontando le ultime immagini e la porta avanti.
 *
 * 1. Movimento: ogni zona di circa 60 km cerca lo spostamento che spiega meglio *più* coppie di immagini
 *    insieme (così una singola immagine sporca non lo rovina), con precisione inferiore al pixel.
 * 2. Le zone senza pioggia, o poco sicure, prendono il movimento di quelle vicine.
 * 3. La pioggia segue le curve del movimento (non una linea retta) partendo sempre dall'ultima immagine vera.
 * 4. Più si va avanti, meno i dettagli piccoli sono prevedibili: si sfumano in proporzione.
 *
 * Le immagini sono griglie [w] x [h] di intensità logaritmica 0..254, con 255 = nessun dato.
 */
class Nowcast(private val w: Int, private val h: Int, private val p: Params = Params()) {

    class Params(
        /** Sfumatura dei dettagli: raggio in pixel dopo 60 minuti (0 = nessuna). */
        val blur: Double = 3.0,
        /** Quanto conta la tendenza a crescere o indebolirsi vista nell'ultima mezz'ora (0 = niente). */
        val trend: Double = 0.0,
        /** Distanza (in passi di blocco) a cui le zone vicine si influenzano. */
        val reach: Double = 2.0,
    )

    class Image(val time: Long, val q: ByteArray)

    private val lw = w / 4
    private val lh = h / 4
    private val mw = w / 2
    private val mh = h / 2

    /** Griglia ridotta: media di [f] x [f] pixel. */
    private fun shrink(q: ByteArray, f: Int, dw: Int, dh: Int): IntArray {
        val out = IntArray(dw * dh)
        for (y in 0 until dh) for (x in 0 until dw) {
            var sum = 0
            for (yy in 0 until f) for (xx in 0 until f) {
                val v = q[(y * f + yy) * w + x * f + xx].toInt() and 0xFF
                if (v != 255) sum += v
            }
            out[y * dw + x] = sum / (f * f)
        }
        return out
    }

    private class Pair4(val a4: IntArray, val b4: IntArray, val a2: IntArray, val b2: IntArray, val minutes: Double, val weight: Double)

    /** Movimento in pixel al minuto, su una griglia ogni [STEP] pixel. */
    class Motion(val nx: Int, val ny: Int, val vx: FloatArray, val vy: FloatArray)

    private fun cost(a: IntArray, b: IntArray, gw: Int, gh: Int, ox: Int, oy: Int, n: Int, dx: Int, dy: Int): Long {
        var c = 0L
        for (y in oy until oy + n) {
            val sy = y - dy
            for (x in ox until ox + n) {
                val sx = x - dx
                val pv = if (sx in 0 until gw && sy in 0 until gh) a[sy * gw + sx] else 0
                c += abs(b[y * gw + x] - pv)
            }
        }
        return c
    }

    fun motion(images: List<Image>): Motion? {
        val small = images.map { shrink(it.q, 4, lw, lh) to shrink(it.q, 2, mw, mh) }
        // coppie distanti circa 20 minuti: la più recente conta di più
        val pairs = ArrayList<Pair4>()
        var gap = 0.0
        for (j in images.indices.reversed()) {
            val i = images.indices.filter { it < j && abs((images[j].time - images[it].time) / 60_000.0 - 20) <= 5 }
                .minByOrNull { abs((images[j].time - images[it].time) / 60_000.0 - 20) } ?: continue
            val minutes = (images[j].time - images[i].time) / 60_000.0
            if (gap == 0.0) gap = minutes
            if (abs(minutes - gap) > 0.5) continue
            pairs += Pair4(small[i].first, small[j].first, small[i].second, small[j].second, minutes, 1.0 / (1 + pairs.size))
            if (pairs.size == 3) break
        }
        if (pairs.isEmpty()) return null
        val nx = (lw - BLOCK) / HOP + 1
        val ny = (lh - BLOCK) / HOP + 1
        val vx = DoubleArray(nx * ny); val vy = DoubleArray(nx * ny); val sure = DoubleArray(nx * ny)
        val last = pairs[0].b4
        for (j in 0 until ny) for (i in 0 until nx) {
            val ox = i * HOP; val oy = j * HOP
            var wet = 0
            for (y in oy until oy + BLOCK) for (x in ox until ox + BLOCK) if (last[y * lw + x] > 12) wet++
            if (wet < BLOCK * BLOCK / 20) continue
            // ricerca larga (4 px alla volta), poi fine (2 px), poi il minimo della parabola
            var best = Double.MAX_VALUE; var bx = 0; var by = 0
            var still = 0.0
            var sum = 0.0; var count = 0
            for (dy in -RANGE..RANGE) for (dx in -RANGE..RANGE) {
                var c = 0.0
                for (q in pairs) c += q.weight * cost(q.a4, q.b4, lw, lh, ox, oy, BLOCK, dx, dy)
                if (dx == 0 && dy == 0) still = c
                sum += c; count++
                if (c < best) { best = c; bx = dx; by = dy }
            }
            fun fine(dx: Int, dy: Int): Double { var c = 0.0; for (q in pairs) c += q.weight * cost(q.a2, q.b2, mw, mh, ox * 2, oy * 2, BLOCK * 2, dx, dy); return c }
            var fb = Double.MAX_VALUE; var fx = bx * 2; var fy = by * 2
            for (dy in by * 2 - 2..by * 2 + 2) for (dx in bx * 2 - 2..bx * 2 + 2) { val c = fine(dx, dy); if (c < fb) { fb = c; fx = dx; fy = dy } }
            fun vertex(l: Double, m: Double, r: Double): Double { val d = l - 2 * m + r; return if (d <= 1e-6) 0.0 else ((l - r) / (2 * d)).coerceIn(-0.5, 0.5) }
            val sx = fx + vertex(fine(fx - 1, fy), fb, fine(fx + 1, fy))
            val sy = fy + vertex(fine(fx, fy - 1), fb, fine(fx, fy + 1))
            val k = j * nx + i
            vx[k] = sx * 2 / gap; vy[k] = sy * 2 / gap
            // sicuro se il minimo è netto rispetto alla media degli spostamenti provati e non sta sul bordo
            val edge = abs(bx) == RANGE || abs(by) == RANGE
            val mean = sum / count
            sure[k] = if (edge || mean <= 0 || (still == 0.0)) 0.0 else wet * (1 - best / mean).coerceAtLeast(0.0)
        }
        fun median(v: List<Pair<Double, Double>>): Double {
            val s = v.sortedBy { it.first }; val half = s.sumOf { it.second } / 2
            var acc = 0.0
            for ((x, ww) in s) { acc += ww; if (acc >= half) return x }
            return 0.0
        }
        val good = sure.indices.filter { sure[it] > 0 }
        if (good.isEmpty()) return null
        val gx = median(good.map { vx[it] to sure[it] })
        val gy = median(good.map { vy[it] to sure[it] })
        // scarta i vettori troppo diversi dai vicini
        val keep = DoubleArray(sure.size)
        for (k in good) {
            val near = good.filter { abs(it % nx - k % nx) <= 3 && abs(it / nx - k / nx) <= 3 }
            val mx = median(near.map { vx[it] to sure[it] }); val my = median(near.map { vy[it] to sure[it] })
            val off = hypot(vx[k] - mx, vy[k] - my)
            keep[k] = if (off > 0.45) 0.0 else sure[k]
        }
        val outX = FloatArray(nx * ny); val outY = FloatArray(nx * ny)
        val base = BLOCK * BLOCK * 0.02
        for (j in 0 until ny) for (i in 0 until nx) {
            var ww = base; var sx = base * gx; var sy = base * gy
            for (k in good) if (keep[k] > 0) {
                val d2 = ((k % nx - i) * (k % nx - i) + (k / nx - j) * (k / nx - j)).toDouble()
                if (d2 > 36 * p.reach) continue
                val g = keep[k] * exp(-d2 / (2 * p.reach * p.reach))
                ww += g; sx += g * vx[k]; sy += g * vy[k]
            }
            outX[j * nx + i] = (sx / ww).toFloat(); outY[j * nx + i] = (sy / ww).toFloat()
        }
        return Motion(nx, ny, outX, outY)
    }

    /** Valore della griglia [a] (nx x ny) nel punto, tra i quattro vicini. */
    private fun at(a: FloatArray, nx: Int, ny: Int, gx: Float, gy: Float): Float {
        val x = gx.coerceIn(0f, nx - 1f); val y = gy.coerceIn(0f, ny - 1f)
        val i = x.toInt().coerceAtMost((nx - 2).coerceAtLeast(0)); val j = y.toInt().coerceAtMost((ny - 2).coerceAtLeast(0))
        val i1 = (i + 1).coerceAtMost(nx - 1); val j1 = (j + 1).coerceAtMost(ny - 1)
        val tx = x - i; val ty = y - j
        return (a[j * nx + i] * (1 - tx) + a[j * nx + i1] * tx) * (1 - ty) + (a[j1 * nx + i] * (1 - tx) + a[j1 * nx + i1] * tx) * ty
    }

    /** Le immagini previste, una ogni [stepMin] minuti fino a [maxMin]. */
    fun forecast(images: List<Image>, stepMin: Int, maxMin: Int): List<Image> {
        val m = motion(images) ?: return emptyList()
        val now = images.last()
        val cw = w / CELL + 2; val ch = h / CELL + 2
        val vx = FloatArray(cw * ch); val vy = FloatArray(cw * ch)
        for (y in 0 until ch) for (x in 0 until cw) {
            val gx = (x * CELL / 4f - BLOCK / 2f) / HOP; val gy = (y * CELL / 4f - BLOCK / 2f) / HOP
            vx[y * cw + x] = at(m.vx, m.nx, m.ny, gx, gy); vy[y * cw + x] = at(m.vy, m.nx, m.ny, gx, gy)
        }
        val grow = if (p.trend > 0) trendMap(images, vx, vy, cw, ch) else null
        // spostamento totale da ogni punto d'arrivo al punto di partenza nell'ultima immagine
        var dx = FloatArray(cw * ch); var dy = FloatArray(cw * ch)
        val out = ArrayList<Image>()
        val sub = 5 // minuti per passo: la pioggia segue le curve
        for (minute in sub..maxMin step sub) {
            val ndx = FloatArray(cw * ch); val ndy = FloatArray(cw * ch)
            for (y in 0 until ch) for (x in 0 until cw) {
                val k = y * cw + x
                // velocità a metà strada
                val hx = x - vx[k] * sub / 2 / CELL; val hy = y - vy[k] * sub / 2 / CELL
                val sx = at(vx, cw, ch, hx, hy) * sub; val sy = at(vy, cw, ch, hx, hy) * sub
                ndx[k] = sx + at(dx, cw, ch, x - sx / CELL, y - sy / CELL)
                ndy[k] = sy + at(dy, cw, ch, x - sx / CELL, y - sy / CELL)
            }
            dx = ndx; dy = ndy
            if (minute % stepMin == 0) out += Image(now.time + minute * 60_000L, move(now.q, dx, dy, cw, ch, minute, grow))
        }
        return out
    }

    private fun move(q: ByteArray, dx: FloatArray, dy: FloatArray, cw: Int, ch: Int, minute: Int, grow: FloatArray?): ByteArray {
        val src = blur(q, p.blur * minute / 60)
        val out = ByteArray(w * h)
        // la tendenza si esaurisce in circa mezz'ora
        val push = if (grow == null) 0f else (p.trend * (1 - exp(-minute / 30.0))).toFloat()
        for (y in 0 until h) {
            val gy = y.toFloat() / CELL
            for (x in 0 until w) {
                val o = y * w + x
                if (q[o] == NONE) { out[o] = NONE; continue }
                val gx = x.toFloat() / CELL
                val sx = x - at(dx, cw, ch, gx, gy); val sy = y - at(dy, cw, ch, gx, gy)
                if (sx < 0 || sy < 0 || sx > w - 1 || sy > h - 1) continue
                val i = sx.toInt().coerceAtMost(w - 2); val j = sy.toInt().coerceAtMost(h - 2)
                val tx = sx - i; val ty = sy - j
                val k = j * w + i
                var v = (src[k] * (1 - tx) + src[k + 1] * tx) * (1 - ty) + (src[k + w] * (1 - tx) + src[k + w + 1] * tx) * ty
                if (grow != null && v > 0) v += at(grow, cw, ch, sx / CELL, sy / CELL) * push
                out[o] = if (v < MIN_Q) 0 else v.roundToInt().coerceAtMost(254).toByte()
            }
        }
        return out
    }

    /** Media mobile (tre passate = quasi gaussiana); i punti senza dati valgono 0. */
    private fun blur(q: ByteArray, sigma: Double): FloatArray {
        var a = FloatArray(w * h) { val v = q[it].toInt() and 0xFF; if (v == 255) 0f else v.toFloat() }
        val r = sigma.roundToInt()
        if (r < 1) return a
        repeat(2) { a = box(a, w, h, r) }
        return a
    }

    private fun box(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val t = FloatArray(a.size); val o = FloatArray(a.size)
        val n = 2 * r + 1
        for (y in 0 until h) {
            var s = 0f
            for (x in -r..r) s += a[y * w + x.coerceIn(0, w - 1)]
            for (x in 0 until w) { t[y * w + x] = s / n; s += a[y * w + (x + r + 1).coerceAtMost(w - 1)] - a[y * w + (x - r).coerceAtLeast(0)] }
        }
        for (x in 0 until w) {
            var s = 0f
            for (y in -r..r) s += t[y.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) { o[y * w + x] = s / n; s += t[(y + r + 1).coerceAtMost(h - 1) * w + x] - t[(y - r).coerceAtLeast(0) * w + x] }
        }
        return o
    }

    /** Di quanto è cambiata l'intensità negli ultimi 30 minuti, seguendo la pioggia (media su zone larghe). */
    private fun trendMap(images: List<Image>, vx: FloatArray, vy: FloatArray, cw: Int, ch: Int): FloatArray? {
        val now = images.last()
        val old = images.lastOrNull { (now.time - it.time) / 60_000.0 in 25.0..35.0 } ?: return null
        val min = (now.time - old.time) / 60_000f
        val diff = FloatArray(cw * ch); val wet = FloatArray(cw * ch)
        for (y in 0 until h step 2) for (x in 0 until w step 2) {
            val k = (y / CELL) * cw + x / CELL
            val sx = (x - vx[k] * min).roundToInt(); val sy = (y - vy[k] * min).roundToInt()
            if (sx !in 0 until w || sy !in 0 until h) continue
            val a = old.q[sy * w + sx].toInt() and 0xFF; val b = now.q[y * w + x].toInt() and 0xFF
            if (a == 255 || b == 255 || (a < 10 && b < 10)) continue
            diff[k] += (b - a).toFloat(); wet[k] += 1f
        }
        var d = diff; var n = wet
        repeat(2) { d = box(d, cw, ch, 4); n = box(n, cw, ch, 4) }
        return FloatArray(cw * ch) { if (n[it] < 0.2f) 0f else (d[it] / n[it]).coerceIn(-30f, 30f) }
    }

    private companion object {
        const val NONE: Byte = -1
        /** Lato del blocco, passo tra i blocchi e spostamento massimo cercato, in pixel della griglia ridotta di 4. */
        const val BLOCK = 12
        const val HOP = 6
        const val RANGE = 8
        const val CELL = 8
        /** Sotto questa intensità (circa 0,1 mm/h) è asciutto. */
        const val MIN_Q = 5f
    }
}
