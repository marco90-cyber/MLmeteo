package com.marco.mlmeteo.desktop

import com.marco.mlmeteo.AppState
import com.marco.mlmeteo.FileLog
import java.io.File

/**
 * Registro dei log: %APPDATA%\MLMeteo\log\mlmeteo.log (massimo 2 MB, poi passa a mlmeteo.1.log).
 * Registra avvio, aggiornamenti, ricerche, errori e crash.
 */
object Log : FileLog(maxBytes = 2_000_000) {
    override val dir: File get() = File(AppState.dir, "log").apply { mkdirs() }

    fun start() {
        Thread.setDefaultUncaughtExceptionHandler { th, ex -> e("Crash nel thread ${th.name}", ex) }
        val rt = Runtime.getRuntime()
        i("Avvio MLMeteo ${System.getProperty("jpackage.app-version") ?: "sviluppo"} · Java ${System.getProperty("java.version")} · " +
            "${System.getProperty("os.name")} ${System.getProperty("os.version")} · memoria max ${rt.maxMemory() / 1_000_000} MB")
    }

    fun memory(): String {
        val rt = Runtime.getRuntime()
        return "${(rt.totalMemory() - rt.freeMemory()) / 1_000_000} MB usati su ${rt.maxMemory() / 1_000_000} MB"
    }
}
