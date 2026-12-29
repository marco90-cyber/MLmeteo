package com.marco.mlmeteo

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

// Pezzi comuni ai modelli scaricati come file GRIB (GFS, ICON, ECMWF, ICON-2I, WRF).

/** Cartella dei file scaricati dei modelli (impostata all'avvio dell'app). */
lateinit var modelCacheDir: File

/** Nome breve e stabile per salvare in cache il file di un indirizzo. */
internal fun cacheKey(url: String): String = (url.hashCode().toLong() and 0xffffffffL).toString(16)

/**
 * Legge un GRIB dalla cache oppure lo scarica con [download] e lo salva in [f].
 * Restituisce null se lo scaricamento non riesce o il contenuto non è un GRIB.
 */
internal inline fun cachedGrib(f: File, download: () -> ByteArray?): ByteArray? {
    if (f.exists() && f.length() > 100) return f.readBytes()
    val b = download() ?: return null
    if (b.size < 16 || b[0] != 'G'.code.toByte()) return null
    f.parentFile?.mkdirs()
    try { f.writeBytes(b) } catch (e: Exception) { }
    return b
}

/** Toglie da [folder] i file che non servono più. */
internal fun keepOnly(folder: File, names: Set<String>) {
    folder.listFiles()?.forEach { if (it.name !in names) it.delete() }
}

/** Prova le corse di un modello in ordine: se una non è completa o non si scarica passa alla successiva. */
internal suspend fun <R, T> firstWorkingRun(runs: List<R>, message: String, load: suspend (R) -> T): T {
    var lastError: Exception? = null
    for (run in runs) {
        try {
            return load(run)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e
        }
    }
    throw lastError ?: IOException(message)
}

/**
 * Scarica [vars] variabili per ogni passo di [steps], [parallel] file alla volta.
 * Il risultato ha per chiave (variabile, passo); i dati che [fetch] non trova (null) mancano dalla mappa.
 */
internal suspend fun <T : Any> downloadSteps(
    vars: Int, steps: List<Int>, progress: (Int, Int) -> Unit, parallel: Int = 4, fetch: suspend (Int, Int) -> T?,
): Map<Pair<Int, Int>, T> = coroutineScope {
    val out = HashMap<Pair<Int, Int>, T>()
    val jobs = (0 until vars).flatMap { v -> steps.map { v to it } }
    var done = 0
    for (chunk in jobs.chunked(parallel)) {
        chunk.map { job ->
            async(Dispatchers.IO) {
                val data = fetch(job.first, job.second)
                val n = synchronized(out) { if (data != null) out[job] = data; ++done }
                progress(n, jobs.size)
            }
        }.awaitAll()
    }
    out
}

/**
 * File dei modelli di ItaliaMeteo (meteohub), usati da ICON-2I e WRF.
 *
 * Ogni variabile ha un file GRIB con un messaggio per ogni ora: si scaricano solo i messaggi
 * che servono con richieste HTTP "Range" e si tengono in cache nella cartella [folder].
 */
internal class Meteohub(
    private val base: String,
    private val label: String,
    private val folder: String,
    private val prefix: String,
    private val maxMessages: Int,
) {
    private val offsets = HashMap<String, List<Pair<Long, Long>>>()
    private val fileNames = HashMap<String, String>()

    /** Corse disponibili (yyyyMMddHH), dalla più recente. */
    fun runs(): List<String> {
        val html = Net.get("$base/")
        return Regex("href=\"(\\d{10})/\"").findAll(html).map { it.groupValues[1] }.toList().sorted().reversed()
    }

    /** Indirizzo del file di una variabile; "T@850" = cartella T, file del livello 850 hPa. */
    private fun fileUrl(run: String, variable: String): String? {
        val key = "$run/$variable"
        fileNames[key]?.let { return it }
        val dir = variable.substringBefore('@')
        val lev = variable.substringAfter('@', "")
        val html = try { Net.get("$base/$run/$dir/") } catch (e: Exception) { return null }
        val names = Regex("href=\"([^\"]+\\.grib)\"").findAll(html).map { it.groupValues[1] }.toList()
        val name = (if (lev.isEmpty()) names.firstOrNull() else names.firstOrNull { it.endsWith("isobaricInhPa-$lev.grib") }) ?: return null
        return "$base/$run/$dir/$name".also { fileNames[key] = it }
    }

    /** Indirizzo del file di ogni variabile; errore se ne manca una. */
    fun fileUrls(run: String, variables: List<String>): Map<String, String> =
        variables.associateWith { fileUrl(run, it) ?: throw IOException("File $it mancante") }

    /** Le prossime [hours] ore da [first] presenti in tutti i file; errore se la corsa è ancora incompleta. */
    suspend fun steps(run: String, urls: Collection<String>, first: Int, hours: Int): List<Int> {
        val available = withContext(Dispatchers.IO) { urls.minOf { messages(it).size } }
        if (available < first + 3) throw IOException("Corsa $run incompleta")
        return (first..(first + hours).coerceAtMost(available - 1)).toList()
    }

    private fun range(url: String, from: Long, len: Long): ByteArray {
        val b = try {
            Net.fetch(url, 20000, 30000, from to len)
        } catch (e: IOException) {
            throw IOException("$label: ${e.message}")
        }
        return if (b.size > len) b.copyOf(len.toInt()) else b
    }

    /** Posizione (inizio, lunghezza) di ogni messaggio GRIB nel file: un messaggio per ora. */
    private fun messages(url: String): List<Pair<Long, Long>> {
        offsets[url]?.let { return it }
        val out = ArrayList<Pair<Long, Long>>()
        var off = 0L
        while (out.size < maxMessages) {
            val head = try { range(url, off, 16) } catch (e: Exception) { break }
            if (head.size < 16 || head[0] != 'G'.code.toByte() || head[1] != 'R'.code.toByte()) break
            val len = ByteBuffer.wrap(head, 8, 8).order(ByteOrder.BIG_ENDIAN).long
            out += off to len
            off += len
        }
        if (out.isNotEmpty()) offsets[url] = out
        return out
    }

    /** Messaggio numero [index] del file, dalla cache o scaricato. */
    fun messageBytes(url: String, index: Int): ByteArray? {
        val (off, len) = messages(url).getOrNull(index) ?: return null
        val f = File(modelCacheDir, "$folder/$prefix${cacheKey(url)}_$index.grib")
        if (f.exists() && f.length() == len) return f.readBytes()
        val b = range(url, off, len)
        f.parentFile?.mkdirs()
        try { f.writeBytes(b) } catch (e: Exception) { }
        return b
    }

    /** Toglie dalla cache i file di corse vecchie. */
    fun cleanCache(keepUrls: Set<String>) {
        val keep = keepUrls.map { prefix + cacheKey(it) }.toSet()
        File(modelCacheDir, folder).listFiles()?.forEach { if (it.name.substringBefore('_') !in keep) it.delete() }
    }

    companion object {
        /** Ora di una corsa indicata come yyyyMMddHH (UTC). */
        fun runTime(run: String): ZonedDateTime =
            LocalDateTime.parse(run, DateTimeFormatter.ofPattern("yyyyMMddHH")).atZone(ZoneOffset.UTC)
    }
}
