package com.marco.mlmeteo

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Registro dei log (come nella versione Windows): file mlmeteo.log nella memoria dell'app,
 * massimo 1 MB poi passa a mlmeteo.1.log. Registra avvio, aggiornamenti, errori e crash.
 * Si vede e si condivide da Impostazioni → Informazioni → Registro.
 */
object AppLog : FileLog(maxBytes = 1_000_000) {
    override var dir: File? = null
        private set
    private var started = false

    /** Da chiamare all'avvio dell'app e dei lavori in background (più volte non fa danni). */
    @Synchronized
    fun init(ctx: Context) {
        if (dir != null) return
        dir = File(ctx.applicationContext.filesDir, "log").apply { mkdirs() }
        verbose = ctx.getSharedPreferences("mllog", Context.MODE_PRIVATE).getBoolean("verbose", false)
        AlertsRepo.logger = { w(it) }
        if (!started) {
            started = true
            val prev = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { th, ex ->
                e("Crash nel thread ${th.name}", ex)
                prev?.uncaughtException(th, ex)
            }
            val ver = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (x: Exception) { "?" }
            i("Avvio MLMeteo $ver · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
        }
    }

    fun setVerbose(ctx: Context, on: Boolean) {
        verbose = on
        ctx.getSharedPreferences("mllog", Context.MODE_PRIVATE).edit().putBoolean("verbose", on).apply()
        i("Log dettagliato ${if (on) "attivato" else "disattivato"}")
    }

    fun clear() {
        dir?.listFiles()?.forEach { it.delete() }
        i("Registro svuotato")
    }
}
