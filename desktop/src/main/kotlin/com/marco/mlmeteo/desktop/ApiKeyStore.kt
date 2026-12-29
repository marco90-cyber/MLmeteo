package com.marco.mlmeteo.desktop

import com.marco.mlmeteo.AppState
import org.json.JSONObject
import java.io.File

/**
 * Chiavi API cifrate con la protezione dati di Windows (DPAPI, tramite PowerShell):
 * il file si può leggere solo con lo stesso utente e sullo stesso PC.
 */
object ApiKeyStore {
    private val file get() = File(AppState.dir, "chiavi.txt")

    /** Esegue [script]; il testo passa da una variabile d'ambiente, così non compare nella riga di comando. */
    private fun powershell(script: String, input: String): String? = try {
        val b = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", "\$ErrorActionPreference='Stop'; $script")
        b.redirectError(ProcessBuilder.Redirect.DISCARD)
        b.environment()["MLMETEO_IN"] = input
        val p = b.start()
        p.outputStream.close()
        val out = p.inputStream.bufferedReader().readText().trim()
        if (p.waitFor() == 0 && out.isNotEmpty()) out else null
    } catch (e: Exception) { null }

    fun encrypt(text: String) = powershell("ConvertTo-SecureString \$env:MLMETEO_IN -AsPlainText -Force | ConvertFrom-SecureString", text)
    fun decrypt(text: String) = powershell("(New-Object Net.NetworkCredential('', (ConvertTo-SecureString \$env:MLMETEO_IN))).Password", text)

    fun load(): Map<String, String> = try {
        if (!file.exists()) emptyMap() else {
            val o = JSONObject(decrypt(file.readText()) ?: "{}")
            o.keys().asSequence().associateWith { o.getString(it) }
        }
    } catch (e: Exception) { emptyMap() }

    /** Se la cifratura non funziona le chiavi non si scrivono in chiaro: valgono solo finché l'app è aperta. */
    @Synchronized
    fun save(keys: Map<String, String>) {
        val enc = encrypt(JSONObject(keys).toString())
        if (enc != null) file.writeText(enc) else Log.w("Chiavi API non salvate: cifratura di Windows non disponibile")
    }
}
