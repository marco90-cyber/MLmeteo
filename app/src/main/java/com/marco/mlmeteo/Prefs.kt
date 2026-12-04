package com.marco.mlmeteo

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

object Prefs {
    private const val NAME = "mlmeteo"
    private fun sp(ctx: Context): SharedPreferences = ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    /** File a parte per le chiavi API: cifrato con il Keystore ed escluso dal backup (vedi backup_rules.xml). */
    private const val SECRETS = "mlmeteo_secrets"
    private fun secrets(ctx: Context): SharedPreferences = ctx.getSharedPreferences(SECRETS, Context.MODE_PRIVATE)

    /** Chiavi già decifrate: il Keystore si interroga una sola volta per avvio, mai a ogni lettura delle impostazioni. */
    @Volatile private var keyCache: Map<String, String>? = null
    @Volatile private var keyCacheEnc: String? = null

    /** Da chiamare fuori dal thread principale: il Keystore può essere lento (soprattutto al primo avvio dopo il riavvio del telefono). */
    fun loadKeys(ctx: Context): Map<String, String> {
        val sec = secrets(ctx)
        val enc = sec.getString("apiKeys", null)
        keyCache?.let { if (keyCacheEnc == enc) return it }
        var json = enc?.let { Secrets.decrypt(it) }
        if (json == null) {
            // migrazione: versioni precedenti le tenevano in chiaro nelle preferenze normali
            val legacy = sp(ctx).getString("apiKeys", null)
            if (legacy != null) {
                json = legacy
                // il testo in chiaro si cancella solo dopo aver salvato la versione cifrata
                Secrets.encrypt(legacy)?.let {
                    sec.edit().putString("apiKeys", it).apply()
                    sp(ctx).edit().remove("apiKeys").apply()
                }
            }
        }
        val out = try {
            val o = JSONObject(json ?: "{}")
            o.keys().asSequence().associateWith { o.getString(it) }
        } catch (e: Exception) { emptyMap() }
        keyCache = out
        keyCacheEnc = sec.getString("apiKeys", null)
        return out
    }

    /** withKeys = false: non tocca il Keystore (all'avvio, sul thread principale); le chiavi arrivano dopo da [loadKeys]. */
    fun loadSettings(ctx: Context, withKeys: Boolean = true): Settings {
        val p = sp(ctx)
        val d = Settings()
        val keys = if (withKeys) loadKeys(ctx) else (keyCache ?: emptyMap())
        return Settings(
            sourceId = p.getString("sourceId", d.sourceId) ?: d.sourceId,
            radarId = p.getString("radarId", d.radarId) ?: d.radarId,
            radarModel = (p.getString("radarModel", d.radarModel) ?: d.radarModel).let {
                when (it) {
                    "icon2i", "wrf", "gfs", "iconeu", "icond2", "ecmwf", "multi" -> it
                    "icon_seamless" -> "iconeu"
                    else -> d.radarModel
                }
            },
            icon2iHours = p.getInt("icon2iHours", d.icon2iHours),
            mapBrightness = p.getInt("mapBrightness", d.mapBrightness).coerceIn(30, 100),
            animations = p.getString("animations", d.animations) ?: d.animations,
            uiStyle = p.getString("uiStyle", d.uiStyle) ?: d.uiStyle,
            showLightning = p.getBoolean("showLightning", d.showLightning),
            useWallpaper = p.getBoolean("useWallpaper", d.useWallpaper),
            manualColor = p.getLong("manualColor", d.manualColor),
            mode = p.getString("mode", d.mode) ?: d.mode,
            weatherTint = p.getBoolean("weatherTint", d.weatherTint),
            weatherColors = p.getBoolean("weatherColors", d.weatherColors),
            clothingTips = p.getBoolean("clothingTips2", d.clothingTips),
            iconSet = validIconSet(p.getInt("iconSet", d.iconSet)),
            homeOrder = (p.getString("homeOrder", null)?.takeIf { p.getBoolean("ui2", false) }?.split(',')?.filter { it.isNotBlank() }) ?: d.homeOrder,
            hidden = (p.getString("hidden", "") ?: "").split(',').filter { it.isNotBlank() }.toSet(),
            daysCount = p.getInt("daysCount", d.daysCount),
            tempUnit = p.getString("tempUnit", d.tempUnit) ?: d.tempUnit,
            windUnit = p.getString("windUnit", d.windUnit) ?: d.windUnit,
            rainUnit = p.getString("rainUnit", d.rainUnit) ?: d.rainUnit,
            pressureUnit = p.getString("pressureUnit", d.pressureUnit) ?: d.pressureUnit,
            visUnit = p.getString("visUnit", d.visUnit) ?: d.visUnit,
            clock24 = p.getBoolean("clock24", d.clock24),
            rainDisplay = p.getString("rainDisplay", d.rainDisplay) ?: d.rainDisplay,
            useGps = p.getBoolean("useGps", d.useGps),
            mainPlaceId = p.getString("mainPlaceId", d.mainPlaceId) ?: d.mainPlaceId,
            apiKeys = keys,
            notifAlerts = p.getBoolean("notifAlerts", d.notifAlerts),
            alertMinLevel = p.getInt("alertMinLevel", d.alertMinLevel),
            alertWind = p.getBoolean("alertWind", d.alertWind),
            alertRain = p.getBoolean("alertRain", d.alertRain),
            notifRain = p.getBoolean("notifRain", d.notifRain),
            notifMorning = p.getBoolean("notifMorning", d.notifMorning),
            morningMinutes = p.getInt("morningMinutes", d.morningMinutes),
            notifAfternoon = p.getBoolean("notifAfternoon", d.notifAfternoon),
            afternoonMinutes = p.getInt("afternoonMinutes", d.afternoonMinutes),
            notifEvening = p.getBoolean("notifEvening", d.notifEvening),
            eveningMinutes = p.getInt("eveningMinutes", d.eveningMinutes),
            notifNight = p.getBoolean("notifNight", d.notifNight),
            nightMinutes = p.getInt("nightMinutes", d.nightMinutes),
            notifStatus = p.getBoolean("notifStatus", d.notifStatus),
            quietNight = p.getBoolean("quietNight", d.quietNight),
            updateFreq = p.getInt("updateFreq", d.updateFreq),
            wifiOnly = p.getBoolean("wifiOnly", d.wifiOnly),
        )
    }

    fun saveSettings(ctx: Context, s: Settings) {
        // le chiavi si salvano solo cifrate; se il Keystore non funziona non si scrivono in chiaro.
        // Si riscrivono solo se sono cambiate: così salvare un'impostazione qualsiasi non passa dal Keystore.
        // Se non sono ancora state caricate (avvio) e non ce ne sono in memoria, non si toccano quelle salvate.
        if (keyCache != null || s.apiKeys.isNotEmpty()) {
            if (keyCache != s.apiKeys) {
                val keys = JSONObject()
                s.apiKeys.forEach { (k, v) -> keys.put(k, v) }
                Secrets.encrypt(keys.toString())?.let {
                    secrets(ctx).edit().putString("apiKeys", it).apply()
                    sp(ctx).edit().remove("apiKeys").apply()
                    keyCache = s.apiKeys
                    keyCacheEnc = it
                }
            }
        }
        sp(ctx).edit()
            .putString("sourceId", s.sourceId)
            .putString("radarId", s.radarId)
            .putString("radarModel", s.radarModel)
            .putInt("mapBrightness", s.mapBrightness)
            .putInt("icon2iHours", s.icon2iHours)
            .putString("animations", s.animations)
            .putString("uiStyle", s.uiStyle)
            .putBoolean("showLightning", s.showLightning)
            .putBoolean("useWallpaper", s.useWallpaper)
            .putLong("manualColor", s.manualColor)
            .putString("mode", s.mode)
            .putBoolean("weatherTint", s.weatherTint)
            .putBoolean("weatherColors", s.weatherColors)
            .putBoolean("clothingTips2", s.clothingTips)
            .putBoolean("ui2", true)
            .putInt("iconSet", s.iconSet)
            .putString("homeOrder", s.homeOrder.joinToString(","))
            .putString("hidden", s.hidden.joinToString(","))
            .putInt("daysCount", s.daysCount)
            .putString("tempUnit", s.tempUnit)
            .putString("windUnit", s.windUnit)
            .putString("rainUnit", s.rainUnit)
            .putString("pressureUnit", s.pressureUnit)
            .putString("visUnit", s.visUnit)
            .putBoolean("clock24", s.clock24)
            .putString("rainDisplay", s.rainDisplay)
            .putBoolean("useGps", s.useGps)
            .putString("mainPlaceId", s.mainPlaceId)
            .putBoolean("notifAlerts", s.notifAlerts)
            .putInt("alertMinLevel", s.alertMinLevel)
            .putBoolean("alertWind", s.alertWind)
            .putBoolean("alertRain", s.alertRain)
            .putBoolean("notifRain", s.notifRain)
            .putBoolean("notifMorning", s.notifMorning)
            .putInt("morningMinutes", s.morningMinutes)
            .putBoolean("notifAfternoon", s.notifAfternoon).putInt("afternoonMinutes", s.afternoonMinutes)
            .putBoolean("notifEvening", s.notifEvening).putInt("eveningMinutes", s.eveningMinutes)
            .putBoolean("notifNight", s.notifNight).putInt("nightMinutes", s.nightMinutes)
            .putBoolean("notifStatus", s.notifStatus)
            .putBoolean("quietNight", s.quietNight)
            .putInt("updateFreq", s.updateFreq)
            .putBoolean("wifiOnly", s.wifiOnly)
            .apply()
    }

    /** Scelta del pannello di Meteolandia (serve anche ai widget e al lavoro in background). */
    fun saveFake(ctx: Context) {
        sp(ctx).edit().putString("fakeScenario", FakeWeather.scenario).putString("fakeMoment", FakeWeather.moment).apply()
    }

    private fun loadFake(ctx: Context) {
        FakeWeather.scenario = sp(ctx).getString("fakeScenario", null) ?: "auto"
        FakeWeather.moment = sp(ctx).getString("fakeMoment", null) ?: "auto"
    }

    fun loadPlaces(ctx: Context): List<Place> = try {
        loadFake(ctx)
        val a = JSONArray(sp(ctx).getString("places", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Place(o.getString("id"), o.getString("name"), o.optString("region"), o.getDouble("lat"), o.getDouble("lon"), cc = o.optString("cc"))
        }
    } catch (e: Exception) { emptyList() }

    fun savePlaces(ctx: Context, places: List<Place>) {
        val a = JSONArray()
        places.filter { !it.gps }.forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("region", it.region).put("lat", it.lat).put("lon", it.lon).put("cc", it.cc))
        }
        sp(ctx).edit().putString("places", a.toString()).apply()
    }

    fun loadGps(ctx: Context): Place? {
        val p = sp(ctx)
        if (!p.contains("gpsLat")) return null
        return Place("gps", p.getString("gpsName", "Posizione attuale") ?: "Posizione attuale",
            p.getString("gpsRegion", "Posizione attuale") ?: "Posizione attuale",
            p.getFloat("gpsLat", 0f).toDouble(), p.getFloat("gpsLon", 0f).toDouble(), gps = true, cc = p.getString("gpsCc", "") ?: "")
    }

    fun saveGps(ctx: Context, place: Place) {
        sp(ctx).edit().putFloat("gpsLat", place.lat.toFloat()).putFloat("gpsLon", place.lon.toFloat())
            .putString("gpsName", place.name).putString("gpsRegion", place.region).putString("gpsCc", place.cc).apply()
    }
}


/** Previsioni salvate su disco: l'app parte subito con gli ultimi dati, e widget e notifiche li usano. */
object ForecastStore {
    private fun dir(ctx: Context) = java.io.File(ctx.filesDir, "forecasts").apply { mkdirs() }

    fun save(ctx: Context, placeId: String, f: Forecast) {
        try { java.io.File(dir(ctx), "$placeId.json").writeText(toJson(f).toString()) } catch (e: Exception) { }
    }

    fun load(ctx: Context, placeId: String): Forecast? = try {
        val file = java.io.File(dir(ctx), "$placeId.json")
        if (file.exists()) fromJson(JSONObject(file.readText())) else null
    } catch (e: Exception) { null }

    private fun d(x: Double) = if (x.isNaN()) JSONObject.NULL else x
    private fun JSONObject.dd(k: String) = if (isNull(k)) Double.NaN else optDouble(k)

    fun toJson(f: Forecast): JSONObject {
        val c = f.current
        val cur = JSONObject().put("temp", d(c.temp)).put("feels", d(c.feels)).put("code", c.code).put("isDay", c.isDay)
            .put("humidity", d(c.humidity)).put("dew", d(c.dewPoint)).put("ws", d(c.windSpeed)).put("wd", d(c.windDir))
            .put("wg", d(c.windGusts)).put("p", d(c.pressure)).put("vis", d(c.visibility)).put("uv", d(c.uv)).put("pr", d(c.precip))
        fun hourJson(list: List<Hour>) = JSONArray().also { a ->
            list.forEach { h ->
                a.put(JSONObject().put("t", h.time.toString()).put("temp", d(h.temp)).put("code", h.code).put("day", h.isDay)
                    .put("pp", d(h.precipProb)).put("pr", d(h.precip))
                    .put("ws", d(h.wind)).put("wd", d(h.windDir)).put("wg", d(h.gust)).put("fl", d(h.feels)))
            }
        }
        val days = JSONArray()
        f.days.forEach { x ->
            days.put(JSONObject().put("d", x.date.toString()).put("code", x.code).put("max", d(x.tMax)).put("min", d(x.tMin))
                .put("pp", d(x.precipProb)).put("ps", d(x.precipSum)).put("sr", x.sunrise?.toString() ?: "")
                .put("ss", x.sunset?.toString() ?: "").put("uv", d(x.uvMax)))
        }
        return JSONObject().put("current", cur).put("hours", hourJson(f.hours)).put("past", hourJson(f.todayPast)).put("days", days).put("source", f.sourceName)
            .put("at", f.fetchedAt).put("now", f.localNow.toString()).put("cf", f.confidence).put("sp", d(f.spread))
    }

    fun fromJson(o: JSONObject): Forecast {
        val c = o.getJSONObject("current")
        val cur = Current(c.dd("temp"), c.dd("feels"), c.optInt("code", 3), c.optBoolean("isDay", true), c.dd("humidity"),
            c.dd("dew"), c.dd("ws"), c.dd("wd"), c.dd("wg"), c.dd("p"), c.dd("vis"), c.dd("uv"), c.dd("pr"))
        fun readHours(ha: JSONArray) = (0 until ha.length()).map { i ->
            val h = ha.getJSONObject(i)
            Hour(java.time.LocalDateTime.parse(h.getString("t")), h.dd("temp"), h.optInt("code", 3), h.optBoolean("day", true), h.dd("pp"), h.dd("pr"),
                if (h.has("ws")) h.dd("ws") else Double.NaN, if (h.has("wd")) h.dd("wd") else Double.NaN, if (h.has("wg")) h.dd("wg") else Double.NaN,
                if (h.has("fl")) h.dd("fl") else Double.NaN)
        }
        val hours = readHours(o.getJSONArray("hours"))
        val past = o.optJSONArray("past")?.let { readHours(it) } ?: emptyList()
        val da = o.getJSONArray("days")
        val days = (0 until da.length()).map { i ->
            val x = da.getJSONObject(i)
            Day(java.time.LocalDate.parse(x.getString("d")), x.optInt("code", 3), x.dd("max"), x.dd("min"), x.dd("pp"), x.dd("ps"),
                x.optString("sr").takeIf { it.isNotBlank() }?.let { java.time.LocalDateTime.parse(it) },
                x.optString("ss").takeIf { it.isNotBlank() }?.let { java.time.LocalDateTime.parse(it) }, x.dd("uv"))
        }
        return Forecast(cur, hours, days, o.optString("source"), o.optLong("at"), java.time.LocalDateTime.parse(o.getString("now")),
            o.optInt("cf", -1), if (o.has("sp")) o.dd("sp") else Double.NaN, past)
    }
}
