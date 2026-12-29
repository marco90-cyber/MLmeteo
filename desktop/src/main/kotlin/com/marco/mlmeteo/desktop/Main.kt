package com.marco.mlmeteo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import com.marco.mlmeteo.AppColors
import com.marco.mlmeteo.AppState
import com.marco.mlmeteo.Fmt
import com.marco.mlmeteo.LocalAppColors
import com.marco.mlmeteo.LocalUiStyle
import com.marco.mlmeteo.MapLayer
import com.marco.mlmeteo.MapModels
import com.marco.mlmeteo.MultiMap
import com.marco.mlmeteo.alertColor
import com.marco.mlmeteo.buildColors
import com.marco.mlmeteo.conditionText
import com.marco.mlmeteo.drawWeather
import com.marco.mlmeteo.levelName
import com.marco.mlmeteo.loadHiRes
import com.marco.mlmeteo.materialColors
import com.marco.mlmeteo.skyOf
import com.marco.mlmeteo.styleColors
import com.marco.mlmeteo.uiStyleOf
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Collegamenti dallo stato condiviso alla finestra. */
object Desktop {
    var changed by mutableStateOf(0)
    fun onDataChanged() { changed++ }
    /** Sale a ogni richiesta di mostrare la finestra (secondo avvio, clic sull'icona). */
    var showRequest by mutableStateOf(0)
}

fun main(args: Array<String>) {
    // tutto in italiano, anche i testi di Java e Windows (date, menu, finestre di sistema)
    java.util.Locale.setDefault(java.util.Locale.ITALY)
    // già aperta (anche solo nell'area di notifica)? Mostro quella e chiudo questo avvio
    if ("--selftest" !in args && !SingleInstance.claim { Desktop.showRequest++ }) return
    // una volta sola, prima della finestra (prima veniva ripetuto a ogni ridisegno e duplicava le località)
    AppState.init()
    Log.start()
    Log.i("Località caricate: ${AppState.places.size}")
    app(args)
}

private fun app(args: Array<String>) = application {
    if ("--selftest" in args) LaunchedEffect(Unit) {
        delay(4000); Nav.page = Page.PLACES; delay(1500); Dbg.query = "Palermo"
        fun log(tag: String, i: Int) = println("SELFTEST $tag t=$i n=${AppState.places.size} changed=${Desktop.changed} mem=${Log.memory()}")
        repeat(4) { delay(1000); log("cerca", it) }
        Dbg.lastResults.firstOrNull()?.let { AppState.addPlace(it) }
        repeat(8) { delay(1000); log("aggiunta", it) }
        Dbg.query = "Roma"
        repeat(6) { delay(1000); log("cerca2", it) }
        Nav.page = Page.METEO
        repeat(8) { delay(1000); log("meteo", it) }
        // radar: scarica e disegna ICON-2I e il Multimodello (deve funzionare senza eccezioni)
        Nav.page = Page.RADAR
        val radar = withContext(Dispatchers.IO) {
            // ogni modello della mappa: scarica poche ore, disegna la prima e legge il vento
            val tests = MapModels.map { it.first to MapLayer.RAIN } + listOf("icon2i" to MapLayer.WIND, "gfs" to MapLayer.WIND)
            tests.joinToString(" ") { (model, layer) ->
                "$model-$layer=" + try {
                    val d = loadHiRes(model, layer, 3) { _, _ -> }
                    val img = d.render(0, layer) ?: error("nessuna immagine")
                    if (layer == MapLayer.WIND && d.wind?.invoke(0, 41.9, 12.5) == null) error("niente vento")
                    "${img.width}x${img.height}/${d.times.size}h"
                } catch (e: Throwable) {
                    // un server estero fermo non deve bloccare la pubblicazione: conta solo ItaliaMeteo e il Multimodello
                    (if (model == "icon2i" || model == "multi") "ERRORE" else "NON-RIUSCITO") + "($e)"
                }
            } + " multi=" + MultiMap.lastUsed.joinToString("+")
        }
        println("SELFTEST radar $radar")
        repeat(3) { delay(1000); log("radar", it) }
        exitApplication()
    }
    val tray = rememberTrayState()
    // avviato con Windows: parte nascosto nell'area di notifica
    var visible by remember { mutableStateOf("--tray" !in args) }
    // un altro avvio ha chiesto di mostrare la finestra
    LaunchedEffect(Desktop.showRequest) { if (Desktop.showRequest > 0) visible = true }
    val saved = remember { WindowPrefs.load() }
    val win = rememberWindowState(
        size = DpSize(saved.w.dp, saved.h.dp),
        position = if (saved.x >= 0) WindowPosition(saved.x.dp, saved.y.dp) else WindowPosition.PlatformDefault,
    )
    val s = AppState.settings
    val place = AppState.mainPlace()
    val f = place?.let { AppState.forecasts[it.id] }
    val alertLevel = place?.let { p -> AppState.alerts[p.id]?.maxOfOrNull { it.level } } ?: 0
    @Suppress("UNUSED_VARIABLE") val tick = Desktop.changed
    val dark = s.uiStyle == "glass" || when (s.mode) { "light" -> false; "dark", "amoled" -> true; else -> WinSys.darkMode() }
    val accent = if (s.useWallpaper) WinSys.accent() ?: Color(s.manualColor) else Color(s.manualColor)
    val colors = styleColors(s.uiStyle, buildColors(dark, s.mode == "amoled", accent, null))

    // icona della finestra (barra delle applicazioni): il tempo attuale, con il pallino delle allerte
    val winIcon: Painter = remember(f?.current?.code, f?.current?.isDay, s.iconSet, alertLevel, colors.accent) {
        BitmapPainter(weatherBitmap(f?.current?.code ?: 2, f?.current?.isDay ?: true, s.iconSet, colors, 64, alertLevel))
    }
    // icona nell'area di notifica: la temperatura
    val trayIcon: Painter = remember(f?.current?.temp, s.tempUnit, dark) {
        BitmapPainter(tempIcon(f?.current?.temp?.let { Fmt(s).tempValue(it) }, dark))
    }
    val tip = if (place != null && f != null) "${place.name} · ${Fmt(s).temp(f.current.temp)} · ${conditionText(f.current.code, f.current.isDay)}"
        else "MLMeteo"

    Tray(
        icon = trayIcon, state = tray, tooltip = tip,
        onAction = { visible = true },
        menu = {
            Item("Apri MLMeteo", onClick = { visible = true })
            Item("Aggiorna", onClick = { AppState.refreshAll(force = true) })
            Separator()
            AppState.places.forEach { p ->
                val pf = AppState.forecasts[p.id]
                Item(p.name + (pf?.let { "  " + Fmt(s).temp(it.current.temp) } ?: ""), onClick = {
                    AppState.selectedId = p.id; Nav.page = Page.METEO; visible = true
                })
            }
            Separator()
            Item("Esci", onClick = { WindowPrefs.save(win); Log.i("Uscita dal menu"); exitApplication() })
        },
    )

    // aggiornamento periodico e notifiche delle allerte
    LaunchedEffect(Unit) {
        AppState.refreshAll()
        while (true) {
            delay((AppState.settings.updateFreq.coerceAtLeast(15)) * 60_000L)
            AppState.refreshAll(force = true)
        }
    }
    val notified = remember { mutableSetOf<String>() }
    LaunchedEffect(Desktop.changed) {
        if (!AppState.settings.notifAlerts) return@LaunchedEffect
        AppState.mainPlace()?.let { p ->
            AppState.alerts[p.id].orEmpty().filter { it.level >= AppState.settings.alertMinLevel && it.id !in notified }.forEach { a ->
                notified += a.id
                tray.sendNotification(Notification("Allerta ${levelName(a.level)} · ${p.name}", a.title, Notification.Type.Warning))
            }
        }
    }

    Window(
        onCloseRequest = {
            WindowPrefs.save(win)
            if (AppState.closeToTray) visible = false else exitApplication()
        },
        state = win, visible = visible, title = "MLMeteo", icon = winIcon,
    ) {
        // porta la finestra davanti (anche se era ridotta a icona)
        LaunchedEffect(Desktop.showRequest, visible) {
            if (Desktop.showRequest > 0 && visible) {
                win.isMinimized = false
                window.toFront(); window.requestFocus()
            }
        }
        DesktopTheme(colors) { App() }
    }
}

@Composable
fun DesktopTheme(c: AppColors, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    CompositionLocalProvider(
        LocalAppColors provides c, LocalUiStyle provides uiStyleOf(AppState.settings.uiStyle, c),
        androidx.compose.ui.platform.LocalLocalization provides ItalianLocalization,
        LocalDensity provides Density(d.density * AppState.zoom / 100f, d.fontScale),
    ) {
        MaterialTheme(colorScheme = materialColors(c, surface = c.card)) { Box(Modifier.fillMaxSize()) { content() } }
    }
}

/** Testi del menu del tasto destro (copia, incolla…) in italiano. */
object ItalianLocalization : androidx.compose.ui.platform.PlatformLocalization {
    override val copy = "Copia"
    override val cut = "Taglia"
    override val paste = "Incolla"
    override val selectAll = "Seleziona tutto"
}

/** Icona del meteo disegnata in un'immagine (finestra e barra delle applicazioni). */
fun weatherBitmap(code: Int, isDay: Boolean, set: Int, c: AppColors, px: Int, alert: Int = 0): ImageBitmap {
    val bmp = ImageBitmap(px, px)
    val canvas = Canvas(bmp)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(px.toFloat(), px.toFloat())) {
        drawWeather(skyOf(code), isDay, set, c.accent, c.ink)
        if (alert > 0) {
            drawCircle(Color.White, px * 0.2f, Offset(px * 0.78f, px * 0.22f))
            drawCircle(alertColor(alert), px * 0.16f, Offset(px * 0.78f, px * 0.22f))
        }
    }
    return bmp
}

/** Icona dell'area di notifica con la temperatura. */
fun tempIcon(temp: Double?, dark: Boolean): ImageBitmap {
    val s = 64
    val img = BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB)
    val g = img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    val txt = temp?.let { "${it.roundToInt()}°" } ?: "–"
    var size = 46
    g.font = Font("Segoe UI", Font.BOLD, size)
    while (g.fontMetrics.stringWidth(txt) > s - 2 && size > 20) { size -= 2; g.font = Font("Segoe UI", Font.BOLD, size) }
    g.color = if (dark) java.awt.Color.WHITE else java.awt.Color(0x1B1B1B)
    val fm = g.fontMetrics
    g.drawString(txt, (s - fm.stringWidth(txt)) / 2, (s - fm.height) / 2 + fm.ascent)
    g.dispose()
    return img.toComposeImageBitmap()
}

/** Grandezza e posizione della finestra, ricordate alla chiusura. */
object WindowPrefs {
    data class W(val w: Int, val h: Int, val x: Int, val y: Int)
    private val file get() = File(AppState.dir, "finestra.txt")
    fun load(): W = try {
        val p = file.readText().trim().split(",").map { it.toInt() }
        W(p[0].coerceAtLeast(480), p[1].coerceAtLeast(480), p[2], p[3])
    } catch (e: Exception) { W(1200, 820, -1, -1) }
    fun save(st: androidx.compose.ui.window.WindowState) {
        try {
            val pos = st.position
            val x = if (pos is WindowPosition.Absolute) pos.x.value.toInt() else -1
            val y = if (pos is WindowPosition.Absolute) pos.y.value.toInt() else -1
            file.writeText("${st.size.width.value.toInt()},${st.size.height.value.toInt()},$x,$y")
        } catch (e: Exception) { }
    }
}

/** Piccole cose di Windows: tema, colore d'accento, avvio automatico. */
object WinSys {
    private fun reg(vararg args: String): String = try {
        val p = ProcessBuilder(listOf("reg") + args).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText().also { p.waitFor() }
    } catch (e: Exception) { "" }

    private var darkCached = false
    private var darkAt = 0L
    fun darkMode(): Boolean {
        if (System.currentTimeMillis() - darkAt < 60_000) return darkCached
        darkAt = System.currentTimeMillis()
        darkCached = darkModeNow()
        return darkCached
    }

    private fun darkModeNow(): Boolean {
        val out = reg("query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "/v", "AppsUseLightTheme")
        return Regex("0x0\\b").containsMatchIn(out.substringAfter("AppsUseLightTheme", ""))
    }

    private var cachedAccent: Color? = null
    private var accentRead = false
    /** Colore d'accento di Windows (registro: AccentColor in formato ABGR). */
    fun accent(): Color? {
        if (accentRead) return cachedAccent
        accentRead = true
        val out = reg("query", "HKCU\\Software\\Microsoft\\Windows\\DWM", "/v", "AccentColor")
        val hex = Regex("0x([0-9a-fA-F]+)").find(out.substringAfter("AccentColor", ""))?.groupValues?.get(1) ?: return null
        val v = hex.toLong(16)
        val r = (v and 0xFF).toInt(); val g = ((v shr 8) and 0xFF).toInt(); val b = ((v shr 16) and 0xFF).toInt()
        cachedAccent = Color(r, g, b)
        return cachedAccent
    }

    private const val RUN = "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Run"
    fun setAutostart(on: Boolean) {
        val exe = System.getProperty("jpackage.app-path") ?: return
        if (on) reg("add", RUN, "/v", "MLMeteo", "/t", "REG_SZ", "/d", "\"$exe\" --tray", "/f")
        else reg("delete", RUN, "/v", "MLMeteo", "/f")
    }

    fun open(url: String) {
        try { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) } catch (e: Exception) { }
    }
}
