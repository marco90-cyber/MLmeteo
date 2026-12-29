package com.marco.mlmeteo.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import com.marco.mlmeteo.*
import kotlinx.coroutines.delay
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

/** Autoverifica: disegna ogni pagina in un'immagine (cartella "schermate"), così si vede com'è venuta senza aprire l'app. */
object Shots {
    private val dir = File("schermate")

    suspend fun all(): String {
        dir.mkdirs()
        val out = ArrayList<String>()
        suspend fun shot(name: String, page: Page, w: Int = 1280, h: Int = 1500) {
            Nav.page = page
            out += try { draw(name, w, h); "$name=ok" } catch (e: Throwable) { "$name=ERRORE($e)" }
        }
        val place = AppState.selected() ?: return "ERRORE nessuna località"
        shot("meteo", Page.METEO)
        shot("meteo-largo", Page.METEO, w = 1700)
        shot("meteo-stretto", Page.METEO, w = 560, h = 2600)
        openHourly(place); HourlyNav.view = "sky"; shot("ore-cielo", Page.HOURLY, h = 900)
        HourlyNav.view = "list"; shot("ore-elenco", Page.HOURLY, h = 900)
        shot("localita", Page.PLACES, h = 700)
        shot("radar", Page.RADAR, w = 560, h = 1100)
        for (cat in SetCat.entries) { SettingsNav.cat = cat; shot("impostazioni-${cat.name.lowercase()}", Page.SETTINGS, h = 1300) }
        AppState.addPlace(FakeWeather.place); delay(3000)
        FakeWeather.scenario = "rain"; AppState.refresh(FakeWeather.place, force = true); delay(3000)
        shot("meteolandia", Page.METEO)
        AppState.update { it.copy(weatherColors = false) }
        shot("senza-colori-meteo", Page.METEO)
        AppState.removePlace(FakeWeather.place)
        AppState.update { it.copy(weatherColors = true) }
        return out.joinToString(" ")
    }

    private suspend fun draw(name: String, w: Int, h: Int) {
        val s = AppState.settings
        val scene = ImageComposeScene(w, h, Density(1f)) {
            DesktopTheme(themeColors(s, false, Color(s.manualColor), AppState.selected()?.let { AppState.forecasts[it.id]?.current })) { App() }
        }
        try {
            // qualche secondo di animazioni: gli indicatori si riempiono e le tessere della mappa arrivano
            for (i in 0 until 25) { scene.render(i * 100_000_000L); delay(80) }
            val png = scene.render(2_600_000_000L).encodeToData(EncodedImageFormat.PNG) ?: error("nessuna immagine")
            File(dir, "$name.png").writeBytes(png.bytes)
        } finally { scene.close() }
    }
}
