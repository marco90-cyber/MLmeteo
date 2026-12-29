package com.marco.mlmeteo

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * Calcoli del Multimodello della pioggia, su griglie [w] x [h] di mm/h (NaN = nessun dato).
 *
 * - [realistic]: la media di più modelli allarga la pioggia e abbassa i picchi, perché ogni modello mette
 *   i rovesci in un punto un po' diverso. Qui la media decide *dove* piove, i modelli decidono *quanto*:
 *   zona per zona, i valori della media vengono riportati alla distribuzione di quelli dei modelli.
 * - [motion] e [between]: tra un'ora e l'altra la pioggia si sposta davvero, invece di sparire qui e
 *   comparire là; così si possono mostrare anche i quarti d'ora.
 */
class RainBlend(private val w: Int, private val h: Int) {

    // ------------------------------------------------------------------ picchi e bordi

    /** Scala logaritmica: 0 = asciutto, circa 28 punti ogni raddoppio. */
    private fun bin(v: Float): Float = if (v < DRY) 0f else (ln(1.0 + v) / LN2 * SCALE).toFloat().coerceIn(1f, BINS - 1.001f)
    private fun rate(b: Float): Float = if (b < 1f) 0f else (2.0.pow(b / SCALE.toDouble()) - 1).toFloat()

    /** Curva "valore della media -> valore realistico" per la zona attorno a ([cx], [cy]). */
    private fun curve(mean: FloatArray, fields: List<FloatArray>, weights: List<FloatArray>, cx: Int, cy: Int): FloatArray? {
        val m = DoubleArray(BINS); val pool = DoubleArray(BINS)
        var n = 0
        for (y in (cy - TILE).coerceAtLeast(0) until (cy + TILE).coerceAtMost(h) step 2) for (x in (cx - TILE).coerceAtLeast(0) until (cx + TILE).coerceAtMost(w) step 2) {
            val p = y * w + x
            val a = mean[p]
            if (a.isNaN()) continue
            var ws = 0f
            for (k in fields.indices) if (!fields[k][p].isNaN()) ws += weights[k][p]
            if (ws <= 0f) continue
            m[bin(a).toInt()] += 1.0
            // ogni punto pesa in tutto 1, diviso tra i modelli che lo coprono
            for (k in fields.indices) { val v = fields[k][p]; if (!v.isNaN()) pool[bin(v).toInt()] += (weights[k][p] / ws).toDouble() }
            n++
        }
        if (n == 0 || pool[0] >= n - 0.5) return null // zona asciutta
        val out = FloatArray(BINS + 1)
        var below = 0.0 // punti della media sotto questo valore
        // mai oltre il valore più alto previsto da un modello in questa zona
        val top = pool.indexOfLast { it > 0 }
        var j = 0; var acc = pool[0]
        for (b in 0 until BINS) {
            // il valore dei modelli che ha sotto di sé la stessa quantità di punti
            while (j < top && acc < below - 1e-6) { j++; acc += pool[j] }
            out[b] = if (j == 0) 0f else j + (1 - (acc - below) / pool[j].coerceAtLeast(1e-9)).coerceIn(0.0, 1.0).toFloat()
            below += m[b]
        }
        out[BINS] = out[BINS - 1]
        return out
    }

    fun realistic(mean: FloatArray, fields: List<FloatArray>, weights: List<FloatArray>): FloatArray {
        val nx = (w - 1) / TILE + 2; val ny = (h - 1) / TILE + 2
        val curves = Array(nx * ny) { curve(mean, fields, weights, it % nx * TILE, it / nx * TILE) }
        val out = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val p = y * w + x
            val v = mean[p]
            if (v.isNaN()) { out[p] = v; continue }
            val b = bin(v)
            if (b < 1f) continue
            val i = b.toInt(); val f = b - i
            // sfuma tra le curve delle quattro zone vicine: niente gradini
            val gx = x / TILE; val gy = y / TILE
            val tx = (x % TILE).toFloat() / TILE; val ty = (y % TILE).toFloat() / TILE
            var s = 0f
            for (dy in 0..1) for (dx in 0..1) {
                val c = curves[(gy + dy) * nx + gx + dx] ?: continue
                s += (c[i] * (1 - f) + c[i + 1] * f) * (if (dx == 0) 1 - tx else tx) * (if (dy == 0) 1 - ty else ty)
            }
            out[p] = rate(s)
        }
        return out
    }

    // ------------------------------------------------------------------ movimento

    /** Spostamento (in celle) tra due mappe, su una griglia di zone. */
    class Motion(val nx: Int, val ny: Int, val dx: FloatArray, val dy: FloatArray)

    private fun shrink(a: FloatArray, f: Int): FloatArray {
        val dw = w / f; val dh = h / f
        return FloatArray(dw * dh) {
            var s = 0f
            for (yy in 0 until f) for (xx in 0 until f) s += bin(a[(it / dw * f + yy) * w + it % dw * f + xx].let { v -> if (v.isNaN()) 0f else v })
            s / (f * f)
        }
    }

    private fun cost(a: FloatArray, b: FloatArray, gw: Int, gh: Int, ox: Int, oy: Int, n: Int, dx: Int, dy: Int): Float {
        // metà spostamento per parte: il movimento vale a metà strada tra le due mappe
        val ax = dx / 2; val ay = dy / 2; val bx = dx - ax; val by = dy - ay
        var c = 0f
        for (y in oy until oy + n) for (x in ox until ox + n) {
            val u = if (x - ax in 0 until gw && y - ay in 0 until gh) a[(y - ay) * gw + x - ax] else 0f
            val v = if (x + bx in 0 until gw && y + by in 0 until gh) b[(y + by) * gw + x + bx] else 0f
            c += abs(u - v)
        }
        return c
    }

    /**
     * Movimento tra una mappa e la successiva, cercando per ogni zona lo spostamento che spiega meglio
     * tutte le coppie di [maps] insieme (il vento cambia poco in poche ore); null se non piove.
     */
    fun motion(maps: List<FloatArray>): Motion? {
        val f = 4
        val gw = w / f; val gh = h / f
        val small = maps.map { shrink(it, f) }; val half = maps.map { shrink(it, 2) }
        if (small.size < 2) return null
        val mw = w / 2; val mh = h / 2
        fun sum(list: List<FloatArray>, gw: Int, gh: Int, ox: Int, oy: Int, n: Int, dx: Int, dy: Int): Float {
            var c = 0f
            for (k in 0 until list.size - 1) c += cost(list[k], list[k + 1], gw, gh, ox, oy, n, dx, dy)
            return c
        }
        val nx = (gw - BLOCK) / HOP + 1; val ny = (gh - BLOCK) / HOP + 1
        val vx = FloatArray(nx * ny); val vy = FloatArray(nx * ny); val sure = FloatArray(nx * ny)
        for (j in 0 until ny) for (i in 0 until nx) {
            val ox = i * HOP; val oy = j * HOP
            var wet = 0f
            for (y in oy until oy + BLOCK) for (x in ox until ox + BLOCK) for (k in 0 until small.size - 1) wet += small[k][y * gw + x] + small[k + 1][y * gw + x]
            if (wet < BLOCK * BLOCK) continue
            val still = sum(small, gw, gh, ox, oy, BLOCK, 0, 0)
            var best = still; var bx = 0; var by = 0
            for (dy in -RANGE..RANGE) for (dx in -RANGE..RANGE) {
                // a parità, vince lo spostamento più corto
                val c = sum(small, gw, gh, ox, oy, BLOCK, dx, dy) + PULL * wet * (dx * dx + dy * dy) / (RANGE * RANGE)
                if (c < best) { best = c; bx = dx; by = dy }
            }
            val k = j * nx + i
            // poi più fine (2 celle), e il minimo della parabola per le frazioni
            fun fine(dx: Int, dy: Int) = sum(half, mw, mh, ox * 2, oy * 2, BLOCK * 2, dx, dy)
            var fb = Float.MAX_VALUE; var fx = bx * 2; var fy = by * 2
            for (dy in by * 2 - 2..by * 2 + 2) for (dx in bx * 2 - 2..bx * 2 + 2) { val c = fine(dx, dy); if (c < fb) { fb = c; fx = dx; fy = dy } }
            fun vertex(l: Float, m: Float, r: Float): Float { val d = l - 2 * m + r; return if (d <= 1e-3f) 0f else ((l - r) / (2 * d)).coerceIn(-0.5f, 0.5f) }
            vx[k] = (fx + vertex(fine(fx - 1, fy), fb, fine(fx + 1, fy))) * 2
            vy[k] = (fy + vertex(fine(fx, fy - 1), fb, fine(fx, fy + 1))) * 2
            sure[k] = wet * (1 - best / still.coerceAtLeast(1e-3f)).coerceIn(0.05f, 1f)
        }
        if (sure.all { it == 0f }) return null
        // rovesci isolati possono ingannare la ricerca: via i movimenti troppo diversi da quelli delle zone vicine
        val keep = FloatArray(sure.size) { k ->
            if (sure[k] == 0f) return@FloatArray 0f
            val near = sure.indices.filter { sure[it] > 0f && abs(it % nx - k % nx) <= 4 && abs(it / nx - k / nx) <= 4 }
            fun median(v: FloatArray): Float {
                val mid = near.sumOf { sure[it].toDouble() } / 2
                var acc = 0.0
                for (q in near.sortedBy { v[it] }) { acc += sure[q]; if (acc >= mid) return v[q] }
                return 0f
            }
            if (abs(vx[k] - median(vx)) + abs(vy[k] - median(vy)) > 6f) sure[k] * 0.01f else sure[k]
        }
        // ogni zona sente quelle vicine: movimento continuo, e le zone asciutte seguono le altre
        val dx = FloatArray(nx * ny); val dy = FloatArray(nx * ny)
        for (j in 0 until ny) for (i in 0 until nx) {
            var s = BLOCK * BLOCK * 0.02f; var sx = 0f; var sy = 0f
            for (jj in 0 until ny) for (ii in 0 until nx) {
                val q = keep[jj * nx + ii]
                if (q == 0f) continue
                val g = q * exp(-((ii - i) * (ii - i) + (jj - j) * (jj - j)) / 2f)
                s += g; sx += g * vx[jj * nx + ii]; sy += g * vy[jj * nx + ii]
            }
            dx[j * nx + i] = sx / s; dy[j * nx + i] = sy / s
        }
        return Motion(nx, ny, dx, dy)
    }

    private fun sample(a: FloatArray, x: Float, y: Float): Float {
        val cx = x.coerceIn(0f, w - 1f); val cy = y.coerceIn(0f, h - 1f)
        val i = cx.toInt().coerceAtMost(w - 2); val j = cy.toInt().coerceAtMost(h - 2)
        val tx = cx - i; val ty = cy - j
        val k = j * w + i
        val p = a[k]; val q = a[k + 1]; val r = a[k + w]; val s = a[k + w + 1]
        val v = (p * (1 - tx) + q * tx) * (1 - ty) + (r * (1 - tx) + s * tx) * ty
        return if (v.isNaN()) 0f else v
    }

    /** La mappa a una frazione [s] (0..1) del tempo tra [a] e [b]. */
    fun between(a: FloatArray, b: FloatArray, m: Motion?, s: Float): FloatArray {
        if (s <= 0.001f) return a
        if (s >= 0.999f) return b
        val out = FloatArray(w * h)
        val scale = 1f / (4 * HOP)
        val off = BLOCK / 2f / HOP
        for (y in 0 until h) {
            val gy = (y * scale - off).coerceIn(0f, ((m?.ny ?: 1) - 1).toFloat())
            for (x in 0 until w) {
                val p = y * w + x
                if (a[p].isNaN() && b[p].isNaN()) { out[p] = Float.NaN; continue }
                var dx = 0f; var dy = 0f
                if (m != null) {
                    val gx = (x * scale - off).coerceIn(0f, (m.nx - 1).toFloat())
                    val i = gx.toInt().coerceAtMost((m.nx - 2).coerceAtLeast(0)); val j = gy.toInt().coerceAtMost((m.ny - 2).coerceAtLeast(0))
                    val i1 = (i + 1).coerceAtMost(m.nx - 1); val j1 = (j + 1).coerceAtMost(m.ny - 1)
                    val tx = gx - i; val ty = gy - j
                    fun at(v: FloatArray) = (v[j * m.nx + i] * (1 - tx) + v[j * m.nx + i1] * tx) * (1 - ty) + (v[j1 * m.nx + i] * (1 - tx) + v[j1 * m.nx + i1] * tx) * ty
                    dx = at(m.dx); dy = at(m.dy)
                }
                out[p] = sample(a, x - dx * s, y - dy * s) * (1 - s) + sample(b, x + dx * (1 - s), y + dy * (1 - s)) * s
            }
        }
        return out
    }

    private fun hits(f: FloatArray, truth: FloatArray): IntArray {
        var hit = 0; var any = 0
        for (i in f.indices) { val a = f[i] >= 0.3f; val b = truth[i] >= 0.3f; if (a && b) hit++; if (a || b) any++ }
        return intArrayOf(hit, any)
    }

    /**
     * Il movimento tra le mappe orarie [maps], ma solo se si dimostra utile con i dati di adesso: lo stima da ore
     * alterne e prova a ricostruire quelle nascoste. Se non indovina nettamente meglio della semplice dissolvenza
     * (capita con rovesci piccoli e sparsi, che nascono e muoiono sul posto) restituisce null.
     */
    fun usefulMotion(maps: List<FloatArray>): Motion? {
        if (maps.size < 5) return null
        val with = IntArray(2); val without = IntArray(2)
        for (start in 0..1) {
            val seen = maps.filterIndexed { i, _ -> i % 2 == start }
            val m = motion(seen) ?: return null
            for (k in start + 1 until maps.size - 1 step 2) {
                hits(between(maps[k - 1], maps[k + 1], m, 0.5f), maps[k]).forEachIndexed { i, v -> with[i] += v }
                hits(between(maps[k - 1], maps[k + 1], null, 0.5f), maps[k]).forEachIndexed { i, v -> without[i] += v }
            }
        }
        fun score(v: IntArray) = v[0].toDouble() / v[1].coerceAtLeast(1)
        return if (score(with) > score(without) * 1.1 + 0.01) motion(maps) else null
    }

    private companion object {
        const val DRY = 0.05f
        const val BINS = 256
        const val SCALE = 28f
        val LN2 = ln(2.0)
        /** Lato delle zone di [realistic], in celle (circa 160 km). */
        const val TILE = 60
        const val BLOCK = 12
        const val HOP = 6
        const val RANGE = 10
        const val PULL = 0.04f
    }
}
