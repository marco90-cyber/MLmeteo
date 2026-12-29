package com.marco.mlmeteo

import com.marco.mlmeteo.desktop.ApiKeyStore
import java.time.LocalDateTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.marco.mlmeteo.desktop.Desktop
import com.marco.mlmeteo.desktop.Log

/**
 * Stato dell'app per Windows (stesso nome e stesse proprietà usate dal codice condiviso).
 * I dati restano in %APPDATA%\MLMeteo.
 */
object AppState {
    val dir: File = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "MLMeteo").apply { mkdirs() }
    private val cache = File(dir, "cache").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var settings by mutableStateOf(Settings(uiStyle = "fluent", useWallpaper = true, useGps = false, mainPlaceId = ""))
        private set
    /** Impostazioni solo per Windows. */
    var closeToTray by mutableStateOf(true)
    var autostart by mutableStateOf(false)
    var zoom by mutableStateOf(100)

    val places = mutableStateListOf<Place>()
    val forecasts = mutableStateMapOf<String, Forecast>()
    val air = mutableStateMapOf<String, AirQuality>()
    val pollen = mutableStateMapOf<String, Pollen>()
    val marine = mutableStateMapOf<String, Marine>()
    val alerts = mutableStateMapOf<String, List<Alert>>()
    val errors = mutableStateMapOf<String, String>()
    var loading by mutableStateOf(false)
    var selectedId by mutableStateOf("")

    /** Allerte già notificate, previsioni del giorno già mandate (fascia -> data) e ultima "pioggia in arrivo": restano tra un avvio e l'altro. */
    private val notifiedAlerts = LinkedHashSet<String>()
    private val sentDigests = HashMap<String, String>()
    private val sentPersonal = LinkedHashSet<String>()
    private var rainSentAt = 0L
    private var rainCheckedAt = 0L

    /** Le chiavi API si decifrano in background: la prima previsione le aspetta. */
    private var keysJob: Job? = null

    private var initDone = false

    fun init() {
        if (initDone) return
        initDone = true
        AlertsRepo.logger = { Log.w(it) }
        AlertsRepo.cacheDir = cache
        modelCacheDir = cache
        load()
        keysJob = scope.launch {
            val keys = withContext(Dispatchers.IO) { ApiKeyStore.load() }
            if (settings.apiKeys.isEmpty() && keys.isNotEmpty()) settings = settings.copy(apiKeys = keys)
        }
        // ultimi dati salvati: la finestra mostra subito qualcosa anche senza rete
        places.forEach { p -> loadForecast(p.id)?.let { forecasts[p.id] = it } }
        if (selectedId.isBlank()) selectedId = mainPlace()?.id ?: ""
    }

    fun mainPlace(): Place? = places.pickMain(settings)
    fun selected(): Place? = places.firstOrNull { it.id == selectedId } ?: mainPlace()

    fun update(f: (Settings) -> Settings) {
        val old = settings
        settings = f(settings)
        save()
        if (old.apiKeys != settings.apiKeys) { val keys = settings.apiKeys; scope.launch(Dispatchers.IO) { ApiKeyStore.save(keys) } }
        if (old.sourceId != settings.sourceId) refreshAll(force = true)
    }

    // ------------------------------------------------------------------ dati

    fun refresh(p: Place, force: Boolean = false) {
        val f = forecasts[p.id]
        if (!force && f != null && System.currentTimeMillis() - f.fetchedAt < 20 * 60_000) return
        scope.launch {
            loading = true
            try {
                keysJob?.join()
                val t0 = System.currentTimeMillis()
                val source = Sources.byId(settings.sourceId)
                // rete non ancora pronta (es. avvio con Windows): un secondo tentativo dopo qualche secondo
                val nf = try { WeatherRepo.forecast(p, source, settings.apiKeys) }
                    catch (e: java.io.IOException) { delay(4000); WeatherRepo.forecast(p, source, settings.apiKeys) }
                forecasts[p.id] = nf
                withContext(Dispatchers.IO) { saveForecast(p.id, nf) }
                errors.remove(p.id)
                Log.d("Previsioni ${p.name} (${settings.sourceId}) in ${System.currentTimeMillis() - t0} ms")
            } catch (e: Exception) {
                errors[p.id] = e.message ?: "Errore"
                Log.e("Previsioni ${p.name} non riuscite", e)
            }
            loading = false
            WeatherRepo.airQuality(p)?.let { air[p.id] = it }
            WeatherRepo.pollen(p).let { if (it != null) pollen[p.id] = it else pollen.remove(p.id) }
            WeatherRepo.marine(p).let { if (it != null) marine[p.id] = it else marine.remove(p.id) }
            loadAlerts(p)
        }
    }

    fun refreshAll(force: Boolean = false) = places.toList().forEach { refresh(it, force) }

    private suspend fun loadAlerts(p: Place) {
        try { alerts[p.id] = AlertsRepo.forPlace(p, f = forecasts[p.id], s = settings) } catch (e: Exception) { }
        Desktop.onDataChanged()
    }

    /** Ricalcola le allerte (ad es. dopo aver cambiato le impostazioni) senza riscaricare le previsioni. */
    fun refreshAlerts() = places.toList().forEach { p -> scope.launch { loadAlerts(p) } }

    private fun forecastFile(id: String) = File(File(dir, "previsioni").apply { mkdirs() }, "$id.json")
    private fun saveForecast(id: String, f: Forecast) = try { forecastFile(id).writeText(ForecastJson.toJson(f).toString()) } catch (e: Exception) { Log.w("Previsione non salvata: ${e.message}") }
    private fun loadForecast(id: String): Forecast? = try {
        forecastFile(id).takeIf { it.exists() }?.let { ForecastJson.fromJson(JSONObject(it.readText())) }
    } catch (e: Exception) { null }

    // ------------------------------------------------------------------ notifiche

    /** Allerte della località principale non ancora notificate. */
    fun newAlerts(): List<Alert> {
        val p = mainPlace() ?: return emptyList()
        if (!settings.notifAlerts) return emptyList()
        val list = alerts[p.id].orEmpty().filter {
            it.level >= settings.alertMinLevel && it.id !in notifiedAlerts && (it.level >= 3 || !quietNow(settings))
        }
        if (list.isNotEmpty()) {
            notifiedAlerts += list.map { it.id }
            while (notifiedAlerts.size > 200) notifiedAlerts.remove(notifiedAlerts.first())
            save()
        }
        return list
    }

    /** Notifiche da mandare adesso (titolo e testo): previsioni del giorno all'orario scelto e pioggia in arrivo. */
    suspend fun dueNotices(): List<Pair<String, String>> {
        val p = mainPlace() ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        val now = LocalDateTime.now()
        val today = now.toLocalDate().toString()
        for ((slot, _) in DigestSlots) {
            // se il PC era spento all'orario scelto, la previsione arriva comunque entro un'ora
            val late = now.hour * 60 + now.minute - digestMinutes(settings, slot)
            if (!digestOn(settings, slot) || late !in 0..60 || sentDigests[slot] == today) continue
            val (title, text) = forecasts[p.id]?.let { dailyDigest(it, settings, slot) } ?: continue
            sentDigests[slot] = today
            out += "${p.name} · $title" to text
        }
        if (!quietNow(settings)) forecasts[p.id]?.let { f ->
            personalNotices(f, air[p.id], settings, sentPersonal).forEach { sentPersonal += it.key; out += "${it.title} · ${p.name}" to it.text }
            while (sentPersonal.size > 50) sentPersonal.remove(sentPersonal.first())
        }
        val t = System.currentTimeMillis()
        if (settings.notifRain && !quietNow(settings) && !FakeWeather.isFake(p) && t - rainSentAt > 3 * 3600_000L && t - rainCheckedAt > 15 * 60_000L) {
            rainCheckedAt = t
            try { rainSoonText(p)?.let { rainSentAt = t; out += it } } catch (e: java.io.IOException) { Log.d("Pioggia in arrivo: ${e.message}") }
        }
        if (out.isNotEmpty()) save()
        return out
    }

    // ------------------------------------------------------------------ località

    fun addPlace(p: Place) {
        if (places.any { it.id == p.id }) return
        Log.i("Aggiunta località ${p.name} (${p.id})")
        places.add(p)
        if (places.size == 1) settings = settings.copy(mainPlaceId = p.id)
        selectedId = p.id
        save()
        refresh(p, true)
    }

    fun removePlace(p: Place) {
        places.removeAll { it.id == p.id }
        listOf(forecasts, air, pollen, marine, alerts, errors).forEach { it.remove(p.id) }
        forecastFile(p.id).delete()
        if (settings.mainPlaceId == p.id) settings = settings.copy(mainPlaceId = places.firstOrNull()?.id ?: "")
        if (selectedId == p.id) selectedId = mainPlace()?.id ?: ""
        save()
    }

    fun movePlace(from: Int, to: Int) {
        if (from !in places.indices || to !in places.indices) return
        val p = places.removeAt(from)
        places.add(to, p)
        save()
    }

    fun setMain(p: Place) = update { it.copy(mainPlaceId = p.id) }

    // ------------------------------------------------------------------ salvataggio

    private val file get() = File(dir, "impostazioni.json")

    fun save() {
        val s = settings
        val o = JSONObject()
            .put("sourceId", s.sourceId).put("iconSet", s.iconSet).put("mode", s.mode).put("uiStyle", s.uiStyle)
            .put("useWallpaper", s.useWallpaper).put("manualColor", s.manualColor).put("animations", s.animations)
            .put("tempUnit", s.tempUnit).put("windUnit", s.windUnit).put("rainUnit", s.rainUnit)
            .put("pressureUnit", s.pressureUnit).put("visUnit", s.visUnit).put("clock24", s.clock24)
            .put("daysCount", s.daysCount).put("mainPlaceId", s.mainPlaceId).put("notifAlerts", s.notifAlerts)
            .put("alertWind", s.alertWind).put("alertRain", s.alertRain).put("alertMinLevel", s.alertMinLevel)
            .put("notifRain", s.notifRain).put("updateFreq", s.updateFreq).put("radarModel", s.radarModel)
            .put("mapBrightness", s.mapBrightness).put("icon2iHours", s.icon2iHours).put("showLightning", s.showLightning)
            .put("weatherColors", s.weatherColors).put("weatherTint", s.weatherTint).put("clothingTips", s.clothingTips)
            .put("rainDisplay", s.rainDisplay).put("quietNight", s.quietNight).put("personal", personalToText(s.personal)).put("sentPersonal", JSONArray(sentPersonal.toList())).put("homeEdited", s.homeOrder != DefaultHomeOrder)
            .put("fakeScenario", FakeWeather.scenario).put("fakeMoment", FakeWeather.moment)
            .put("digests", JSONObject().apply {
                DigestSlots.forEach { (slot, _) -> put(slot, JSONObject().put("on", digestOn(s, slot)).put("at", digestMinutes(s, slot))) }
            })
            .put("notifiedAlerts", JSONArray(notifiedAlerts.toList())).put("sentDigests", JSONObject(sentDigests.toMap())).put("rainSentAt", rainSentAt)
            .put("closeToTray", closeToTray).put("autostart", autostart).put("zoom", zoom).put("selectedId", selectedId)
            .put("hidden", JSONArray(s.hidden.toList())).put("homeOrder", JSONArray(s.homeOrder))
            .put("places", JSONArray().apply {
                places.forEach { p ->
                    put(JSONObject().put("id", p.id).put("name", p.name).put("region", p.region).put("lat", p.lat).put("lon", p.lon).put("cc", p.cc))
                }
            })
        try { file.writeText(o.toString(2)) } catch (e: Exception) { }
    }

    private fun strings(o: JSONObject, key: String): List<String>? = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) } }

    private fun load() {
        if (!file.exists()) return
        try {
            val o = JSONObject(file.readText())
            val d = settings
            settings = d.copy(
                sourceId = o.optString("sourceId", d.sourceId),
                iconSet = validIconSet(o.optInt("iconSet", d.iconSet)),
                mode = o.optString("mode", d.mode),
                uiStyle = o.optString("uiStyle", d.uiStyle),
                useWallpaper = o.optBoolean("useWallpaper", d.useWallpaper),
                manualColor = o.optLong("manualColor", d.manualColor),
                animations = o.optString("animations", d.animations),
                tempUnit = o.optString("tempUnit", d.tempUnit),
                windUnit = o.optString("windUnit", d.windUnit),
                rainUnit = o.optString("rainUnit", d.rainUnit),
                pressureUnit = o.optString("pressureUnit", d.pressureUnit),
                visUnit = o.optString("visUnit", d.visUnit),
                clock24 = o.optBoolean("clock24", d.clock24),
                daysCount = o.optInt("daysCount", d.daysCount),
                mainPlaceId = o.optString("mainPlaceId", d.mainPlaceId),
                notifAlerts = o.optBoolean("notifAlerts", d.notifAlerts),
                alertWind = o.optBoolean("alertWind", d.alertWind),
                alertRain = o.optBoolean("alertRain", d.alertRain),
                alertMinLevel = o.optInt("alertMinLevel", d.alertMinLevel),
                notifRain = o.optBoolean("notifRain", d.notifRain),
                updateFreq = o.optInt("updateFreq", d.updateFreq),
                radarModel = validRadarModel(o.optString("radarModel", d.radarModel)),
                hidden = strings(o, "hidden")?.toSet() ?: d.hidden,
                // l'ordine salvato vale solo se è stato scelto a mano: altrimenti si usa quello predefinito aggiornato
                homeOrder = strings(o, "homeOrder")?.takeIf { o.optBoolean("homeEdited") } ?: d.homeOrder,
                mapBrightness = o.optInt("mapBrightness", d.mapBrightness).coerceIn(30, 100),
                icon2iHours = o.optInt("icon2iHours", d.icon2iHours),
                showLightning = o.optBoolean("showLightning", d.showLightning),
                weatherColors = o.optBoolean("weatherColors", d.weatherColors),
                weatherTint = o.optBoolean("weatherTint", d.weatherTint),
                clothingTips = o.optBoolean("clothingTips", d.clothingTips),
                rainDisplay = o.optString("rainDisplay", d.rainDisplay),
                quietNight = o.optBoolean("quietNight", d.quietNight),
                personal = personalFromText(o.optString("personal", "")),
            )
            o.optJSONObject("digests")?.let { j ->
                DigestSlots.forEach { (slot, _) -> j.optJSONObject(slot)?.let { settings = settings.withDigest(slot, it.optBoolean("on", true), it.optInt("at", digestMinutes(d, slot))) } }
            }
            FakeWeather.scenario = o.optString("fakeScenario", "auto")
            FakeWeather.moment = o.optString("fakeMoment", "auto")
            strings(o, "sentPersonal")?.let { sentPersonal += it }
            strings(o, "notifiedAlerts")?.let { notifiedAlerts += it }
            o.optJSONObject("sentDigests")?.let { j -> j.keys().forEach { sentDigests[it] = j.getString(it) } }
            rainSentAt = o.optLong("rainSentAt", 0L)
            closeToTray = o.optBoolean("closeToTray", true)
            autostart = o.optBoolean("autostart", false)
            zoom = o.optInt("zoom", 100)
            selectedId = o.optString("selectedId", "")
            places.clear()
            o.optJSONArray("places")?.let { a ->
                for (i in 0 until a.length()) {
                    val p = a.getJSONObject(i)
                    if (places.none { it.id == p.getString("id") }) places.add(Place(p.getString("id"), p.getString("name"), p.optString("region"), p.getDouble("lat"), p.getDouble("lon"), cc = p.optString("cc")))
                }
            }
        } catch (e: Exception) { Log.e("Impostazioni non leggibili", e) }
    }
}
