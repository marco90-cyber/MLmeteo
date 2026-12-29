package com.marco.mlmeteo

import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Controlla il Multimodello della mappa sui dati veri di oggi (solo nell'autoverifica). */
object MultiCheck {
    private fun wet(a: FloatArray) = a.count { it >= 0.2f } * 100.0 / a.count { !it.isNaN() }.coerceAtLeast(1)
    private fun peak(a: FloatArray) = a.maxOf { if (it.isNaN()) 0f else it }
    private fun error(f: FloatArray, o: FloatArray): Double {
        var s = 0.0; var n = 0
        for (i in f.indices) if (!f[i].isNaN() && !o[i].isNaN() && (f[i] >= 0.2f || o[i] >= 0.2f)) { s += abs(f[i] - o[i]); n++ }
        return s / n.coerceAtLeast(1)
    }

    private fun csi(f: FloatArray, o: FloatArray): Double {
        var hit = 0; var any = 0
        for (i in f.indices) { val a = f[i] >= 0.5f; val b = o[i] >= 0.5f; if (a && b) hit++; if (a || b) any++ }
        return hit.toDouble() / any.coerceAtLeast(1)
    }

    suspend fun run(): String {
        val all = MultiMap.gather(listOf("icon2i", "wrf", "icond2", "ecmwf", "iconeu")) { _, _ -> }
        val t = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS).plusHours(2)
        val out = StringBuilder(all.joinToString("+") { "${it.id}/${it.run}" })
        // area bagnata e picco: ogni modello, media semplice, media nuova
        for (m in all) MultiMap.field(m, t)?.let { out.append(" | ${m.id} %.1f%% %.1f".format(wet(it), peak(it))) }
        val mean = MultiMap.blend(all, t, realistic = false) ?: return "ERRORE niente dati"
        val new = MultiMap.blend(all, t) ?: return "ERRORE niente dati"
        out.append(" | MEDIA %.1f%% %.1f | NUOVA %.1f%% %.1f".format(wet(mean), peak(mean), wet(new), peak(new)))
        // movimento: si nasconde l'ora di mezzo e la si ricostruisce dalle due vicine
        val calc = RainBlend(MultiMap.grid.ni, MultiMap.grid.nj)
        for (id in listOf("icon2i", "iconeu")) {
            val m = all.firstOrNull { it.id == id } ?: continue
            var fade = 0.0; var move = 0.0; var fadeHit = 0.0; var moveHit = 0.0; var n = 0
            // movimento stimato da ore alterne, così non vede quella nascosta
            val even = calc.motion((-1L..5L step 2).mapNotNull { MultiMap.field(m, t.plusHours(it)) })
            for (h in 0L..4L step 2) {
                val a = MultiMap.field(m, t.plusHours(h - 1)) ?: continue
                val o = MultiMap.field(m, t.plusHours(h)) ?: continue
                val b = MultiMap.field(m, t.plusHours(h + 1)) ?: continue
                val x = FloatArray(a.size) { (a[it] + b[it]) / 2 }; val y = calc.between(a, b, even, 0.5f)
                fade += error(x, o); move += error(y, o); fadeHit += csi(x, o); moveHit += csi(y, o)
                n++
            }
            out.append(" | ora nascosta $id: errore %.3f -> %.3f, centrata %.3f -> %.3f".format(fade / n.coerceAtLeast(1), move / n.coerceAtLeast(1), fadeHit / n.coerceAtLeast(1), moveHit / n.coerceAtLeast(1)))
        }
        val t0 = System.nanoTime()
        val hd = MultiMap.load { _, _ -> }
        val t1 = System.nanoTime(); hd.render(1, MapLayer.RAIN)
        return out.append(" | movimento usato: ${MultiMap.lastMoved} | ${hd.times.size} immagini da ${hd.times.first()} a ${hd.times.last()}, calcolo ${(t1 - t0) / 1_000_000} ms, disegno ${(System.nanoTime() - t1) / 1_000_000} ms").toString()
    }
}
