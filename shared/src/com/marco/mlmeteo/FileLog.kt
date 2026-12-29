package com.marco.mlmeteo

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Registro su file, comune ad Android e Windows: oltre [maxBytes] mlmeteo.log diventa mlmeteo.1.log e si ricomincia. */
abstract class FileLog(private val maxBytes: Long) {
    /** Cartella dei file; null finché non è pronta (le righe si perdono). */
    abstract val dir: File?
    val file: File? get() = dir?.let { File(it, "mlmeteo.log") }
    @Volatile var verbose = false
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    @Synchronized
    private fun write(level: String, msg: String) {
        val f = file ?: return
        try {
            if (f.length() > maxBytes) {
                val old = File(f.parentFile, "mlmeteo.1.log")
                old.delete(); f.renameTo(old)
            }
            f.appendText("${LocalDateTime.now().format(fmt)} $level [${Thread.currentThread().name}] $msg\n")
        } catch (e: Exception) { }
    }

    fun i(msg: String) = write("INFO ", msg)
    fun d(msg: String) { if (verbose) write("DEBUG", msg) }
    fun w(msg: String) = write("WARN ", msg)
    fun e(msg: String, t: Throwable? = null) {
        val st = t?.let { StringWriter().also { w -> it.printStackTrace(PrintWriter(w)) }.toString() } ?: ""
        write("ERROR", if (st.isEmpty()) msg else "$msg\n$st")
    }

    fun tail(lines: Int = 300): String = try { file?.readLines()?.takeLast(lines)?.joinToString("\n") ?: "" } catch (e: Exception) { "" }
}
