package com.marco.mlmeteo

import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs

object Net {
    const val UA = "MLMeteo/1.0 (+https://github.com/marco90-cyber/MLmeteo)"

    fun get(url: String, timeoutMs: Int = 15000, accept: String = "application/json"): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.setRequestProperty("User-Agent", UA)
            c.setRequestProperty("Accept", accept)
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val reason = try { JSONObject(body).optString("reason") } catch (e: Exception) { "" }
                throw IOException(if (reason.isNotBlank()) reason else "Errore HTTP $code")
            }
            return body
        } finally {
            c.disconnect()
        }
    }

    /**
     * Scarica dei byte. Con [range] (inizio, lunghezza) chiede al server solo quel pezzo del file.
     * Lancia un'eccezione se la richiesta non riesce.
     */
    fun fetch(url: String, timeoutMs: Int = 15000, readMs: Int = timeoutMs, range: Pair<Long, Long>? = null): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = timeoutMs
            c.readTimeout = readMs
            c.setRequestProperty("User-Agent", UA)
            if (range != null) c.setRequestProperty("Range", "bytes=${range.first}-${range.first + range.second - 1}")
            val code = c.responseCode
            if (code !in 200..299) throw IOException("Errore HTTP $code")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    /** Come [fetch], ma restituisce null se la richiesta non riesce. */
    fun getBytes(url: String, timeoutMs: Int = 15000, readMs: Int = timeoutMs, range: Pair<Long, Long>? = null): ByteArray? =
        try { fetch(url, timeoutMs, readMs, range) } catch (e: Exception) { null }
}

private fun JSONArray.d(i: Int): Double = if (i < length() && !isNull(i)) optDouble(i) else Double.NaN
private fun JSONObject.d(k: String): Double = if (has(k) && !isNull(k)) optDouble(k) else Double.NaN
private fun fmt(x: Double) = String.format(Locale.US, "%.4f", x)
private fun parseLdt(s: String): LocalDateTime? = try { LocalDateTime.parse(s) } catch (e: Exception) { null }

object WeatherRepo {

    private const val CURRENT = "temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m,weather_code,is_day," +
        "wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,visibility,uv_index,precipitation"
    private const val HOURLY = "temperature_2m,apparent_temperature,weather_code,is_day,precipitation_probability,precipitation,visibility,uv_index," +
        "wind_speed_10m,wind_direction_10m,wind_gusts_10m"
    private const val DAILY = "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max," +
        "precipitation_sum,sunrise,sunset,uv_index_max"

    internal class Parsed(val forecast: Forecast, val utcOffset: Int)

    /** Scarica la previsione per la fonte scelta. */
    suspend fun forecast(place: Place, source: Source, keys: Map<String, String> = emptyMap()): Forecast = withContext(Dispatchers.IO) {
        if (FakeWeather.isFake(place)) return@withContext FakeWeather.forecast()
        when (source.kind) {
            SourceKind.OPEN_METEO -> openMeteo(place, source.model, source.short).forecast
            SourceKind.METNO -> metno(place)
            SourceKind.CONSENSUS -> consensus(place)
            SourceKind.API_KEY -> KeyedSources.fetch(place, source, keys[source.id].orEmpty())
        }
    }

    internal fun openMeteo(place: Place, model: String, label: String, days: Int = 16): Parsed {
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${fmt(place.lat)}&longitude=${fmt(place.lon)}" +
            "&current=$CURRENT&hourly=$HOURLY&daily=$DAILY&timezone=auto&forecast_days=$days" +
            (if (model.isNotBlank()) "&models=$model" else "")
        val o = JSONObject(Net.get(url))
        val off = o.optInt("utc_offset_seconds", 0)
        val c = o.getJSONObject("current")
        val now = parseLdt(c.optString("time")) ?: LocalDateTime.now()
        val current = Current(
            temp = c.d("temperature_2m"),
            feels = c.d("apparent_temperature"),
            code = c.optInt("weather_code", 3),
            isDay = c.optInt("is_day", 1) == 1,
            humidity = c.d("relative_humidity_2m"),
            dewPoint = c.d("dew_point_2m"),
            windSpeed = c.d("wind_speed_10m"),
            windDir = c.d("wind_direction_10m"),
            windGusts = c.d("wind_gusts_10m"),
            pressure = c.d("pressure_msl"),
            visibility = c.d("visibility"),
            uv = c.d("uv_index"),
            precip = c.d("precipitation"),
        )
        val h = o.getJSONObject("hourly")
        val ht = h.getJSONArray("time")
        val hourStart = now.truncatedTo(ChronoUnit.HOURS)
        val hours = ArrayList<Hour>()
        val past = ArrayList<Hour>()
        var visFallback = Double.NaN
        var uvFallback = Double.NaN
        for (i in 0 until ht.length()) {
            val t = parseLdt(ht.getString(i)) ?: continue
            val isPast = t.isBefore(hourStart)
            if (isPast && t.toLocalDate() != now.toLocalDate()) continue
            val temp = h.optJSONArray("temperature_2m")?.d(i) ?: Double.NaN
            if (!temp.ok()) continue
            if (!isPast && hours.isEmpty()) {
                visFallback = h.optJSONArray("visibility")?.d(i) ?: Double.NaN
                uvFallback = h.optJSONArray("uv_index")?.d(i) ?: Double.NaN
            }
            val hour = Hour(
                time = t,
                temp = temp,
                code = (h.optJSONArray("weather_code")?.d(i) ?: 3.0).let { if (it.ok()) it.toInt() else 3 },
                isDay = (h.optJSONArray("is_day")?.d(i) ?: 1.0) == 1.0,
                precipProb = h.optJSONArray("precipitation_probability")?.d(i) ?: Double.NaN,
                precip = h.optJSONArray("precipitation")?.d(i) ?: Double.NaN,
                wind = h.optJSONArray("wind_speed_10m")?.d(i) ?: Double.NaN,
                windDir = h.optJSONArray("wind_direction_10m")?.d(i) ?: Double.NaN,
                gust = h.optJSONArray("wind_gusts_10m")?.d(i) ?: Double.NaN,
                feels = h.optJSONArray("apparent_temperature")?.d(i) ?: Double.NaN,
            )
            if (isPast) past += hour else hours += hour
            if (hours.size >= 96) break
        }
        val d = o.getJSONObject("daily")
        val dt = d.getJSONArray("time")
        val days = ArrayList<Day>()
        for (i in 0 until dt.length()) {
            val max = d.optJSONArray("temperature_2m_max")?.d(i) ?: Double.NaN
            val min = d.optJSONArray("temperature_2m_min")?.d(i) ?: Double.NaN
            if (!max.ok() || !min.ok()) continue
            days += Day(
                date = LocalDate.parse(dt.getString(i)),
                code = (d.optJSONArray("weather_code")?.d(i) ?: 3.0).let { if (it.ok()) it.toInt() else 3 },
                tMax = max,
                tMin = min,
                precipProb = d.optJSONArray("precipitation_probability_max")?.d(i) ?: Double.NaN,
                precipSum = d.optJSONArray("precipitation_sum")?.d(i) ?: Double.NaN,
                sunrise = d.optJSONArray("sunrise")?.optString(i)?.let { parseLdt(it) },
                sunset = d.optJSONArray("sunset")?.optString(i)?.let { parseLdt(it) },
                uvMax = d.optJSONArray("uv_index_max")?.d(i) ?: Double.NaN,
            )
        }
        if (hours.isEmpty() || days.isEmpty()) throw IOException("Nessun dato per questa zona")
        var fixed = current.copy(
            visibility = if (current.visibility.ok()) current.visibility else visFallback,
            uv = if (current.uv.ok()) current.uv else uvFallback,
        )
        var fixedDays: List<Day> = days
        // Alcuni modelli (es. ECMWF) non danno UV o visibilità: li prendo dalla combinazione automatica di Open-Meteo
        if (model.isNotBlank() && (!fixed.uv.ok() || !fixed.visibility.ok() || days.any { !it.uvMax.ok() })) {
            try {
                val e = JSONObject(Net.get(
                    "https://api.open-meteo.com/v1/forecast?latitude=${fmt(place.lat)}&longitude=${fmt(place.lon)}" +
                        "&current=uv_index,visibility&daily=uv_index_max&timezone=auto&forecast_days=16"
                ))
                val ec = e.getJSONObject("current")
                fixed = fixed.copy(
                    uv = if (fixed.uv.ok()) fixed.uv else ec.d("uv_index"),
                    visibility = if (fixed.visibility.ok()) fixed.visibility else ec.d("visibility"),
                )
                val ed = e.getJSONObject("daily")
                val et = ed.getJSONArray("time")
                val uvByDate = (0 until et.length()).associate { LocalDate.parse(et.getString(it)) to (ed.optJSONArray("uv_index_max")?.d(it) ?: Double.NaN) }
                fixedDays = days.map { d -> if (d.uvMax.ok()) d else d.copy(uvMax = uvByDate[d.date] ?: Double.NaN) }
            } catch (ex: Exception) { }
        }
        return Parsed(Forecast(fixed, hours, fixedDays, label, System.currentTimeMillis(), now, todayPast = past), off)
    }

    /** MET Norway (YR.no): temperatura, cielo, vento e pioggia da api.met.no; alba, UV e visibilità da Open-Meteo. */
    private fun metno(place: Place): Forecast {
        val base = openMeteo(place, "", "YR.no")
        val off = ZoneOffset.ofTotalSeconds(base.utcOffset)
        val url = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=${String.format(Locale.US, "%.3f", place.lat)}" +
            "&lon=${String.format(Locale.US, "%.3f", place.lon)}"
        val o = JSONObject(Net.get(url))
        val ts = o.getJSONObject("properties").getJSONArray("timeseries")
        val b = base.forecast
        val hourStart = b.localNow.truncatedTo(ChronoUnit.HOURS)
        val hours = ArrayList<Hour>()
        val baseHours = b.hours.associateBy { it.time }
        val byDay = LinkedHashMap<LocalDate, MutableList<Pair<Double, Int>>>()
        val rainByDay = HashMap<LocalDate, Double>()
        var first: JSONObject? = null
        for (i in 0 until ts.length()) {
            val e = ts.getJSONObject(i)
            val t = LocalDateTime.ofInstant(Instant.parse(e.getString("time")), off)
            val data = e.getJSONObject("data")
            val det = data.getJSONObject("instant").getJSONObject("details")
            val temp = det.d("air_temperature")
            val next = data.optJSONObject("next_1_hours") ?: data.optJSONObject("next_6_hours")
            val symbol = next?.optJSONObject("summary")?.optString("symbol_code") ?: ""
            val code = if (symbol.isNotBlank()) metnoToWmo(symbol) else 3
            val rain = next?.optJSONObject("details")?.d("precipitation_amount") ?: Double.NaN
            if (!t.isBefore(hourStart)) {
                if (first == null) first = e
                if (hours.size < 96 && data.has("next_1_hours")) {
                    val isDay = b.days.firstOrNull { it.date == t.toLocalDate() }?.let { d ->
                        val sr = d.sunrise; val ss = d.sunset
                        sr == null || ss == null || (!t.isBefore(sr) && t.isBefore(ss))
                    } ?: true
                    hours += Hour(t, temp, code, isDay, Double.NaN, rain,
                        wind = det.d("wind_speed") * 3.6, windDir = det.d("wind_from_direction"), gust = det.d("wind_speed_of_gust") * 3.6,
                        // YR.no non dà la percepita: scarto di Open-Meteo applicato alla temperatura di YR.no
                        feels = baseHours[t]?.let { temp + (it.feels - it.temp) } ?: Double.NaN)
                }
            }
            byDay.getOrPut(t.toLocalDate()) { mutableListOf() } += temp to code
            if (data.has("next_1_hours") && rain.ok()) rainByDay[t.toLocalDate()] = (rainByDay[t.toLocalDate()] ?: 0.0) + rain
        }
        val fe = first ?: throw IOException("YR.no: nessun dato")
        val fd = fe.getJSONObject("data")
        val det = fd.getJSONObject("instant").getJSONObject("details")
        val sym = (fd.optJSONObject("next_1_hours") ?: fd.optJSONObject("next_6_hours"))
            ?.optJSONObject("summary")?.optString("symbol_code") ?: ""
        val cur = b.current.copy(
            temp = det.d("air_temperature"),
            code = if (sym.isNotBlank()) metnoToWmo(sym) else b.current.code,
            humidity = det.d("relative_humidity"),
            windSpeed = det.d("wind_speed") * 3.6,
            windDir = det.d("wind_from_direction"),
            pressure = det.d("air_pressure_at_sea_level"),
        )
        val days = b.days.map { d ->
            val list = byDay[d.date]
            if (list == null || list.size < 3) d else {
                val temps = list.map { it.first }.filter { it.ok() }
                val worst = list.map { it.second }.maxByOrNull { severity(it) } ?: d.code
                d.copy(
                    tMax = temps.maxOrNull() ?: d.tMax,
                    tMin = temps.minOrNull() ?: d.tMin,
                    code = worst,
                    precipProb = Double.NaN,
                    precipSum = rainByDay[d.date] ?: d.precipSum,
                )
            }
        }.filter { byDay.containsKey(it.date) }
        return Forecast(cur, if (hours.isEmpty()) b.hours else hours, days.ifEmpty { b.days }, "YR.no", System.currentTimeMillis(), b.localNow, todayPast = b.todayPast)
    }

    private fun severity(code: Int) = when (skyOf(code)) {
        Sky.CLEAR -> 0; Sky.PARTLY -> 1; Sky.CLOUDY -> 2; Sky.FOG -> 3
        Sky.DRIZZLE -> 4; Sky.RAIN -> 5; Sky.SNOW -> 6; Sky.STORM -> 7
    }

    /**
     * Peso di ogni modello nel Multimodello, in base a quanto è lontano l'orario previsto.
     * Nelle prime 48 ore contano di più i modelli ad alta risoluzione (ICON-2I, ECMWF, ICON),
     * dal terzo giorno ECMWF e AIFS, che sono i più affidabili a lungo termine.
     */
    private fun weight(id: String, leadHours: Long): Double = when {
        leadHours <= 48 -> when (id) {
            "arpae" -> 3.0; "ecmwf" -> 2.5; "icon" -> 2.0; "ecmwf_aifs" -> 1.5; "meteofrance" -> 1.5; else -> 1.0
        }
        leadHours <= 96 -> when (id) {
            "ecmwf" -> 3.0; "ecmwf_aifs" -> 2.5; "icon" -> 1.5; else -> 1.0
        }
        else -> when (id) {
            "ecmwf" -> 3.0; "ecmwf_aifs" -> 3.0; else -> 1.0
        }
    }

    /** Multimodello: media pesata dei modelli migliori per l'Italia; pioggia con la mediana pesata. */
    private suspend fun consensus(place: Place): Forecast = coroutineScope {
        val members = Sources.consensusMembers.map { Sources.byId(it) }
        val results: List<Pair<String, Forecast>> = members.map { s ->
            async(Dispatchers.IO) {
                try {
                    s.id to (if (s.kind == SourceKind.METNO) metno(place) else openMeteo(place, s.model, s.short).forecast)
                } catch (e: Exception) { null }
            }
        }.awaitAll().filterNotNull()
        if (results.isEmpty()) throw IOException("Nessuna fonte disponibile")
        // la base è il modello che arriva più lontano (di solito ECMWF)
        val base = results.maxByOrNull { it.second.hours.size + it.second.days.size * 100 }!!.second
        val now = base.localNow

        fun wavg(xs: List<Pair<Double, Double>>): Double {
            val ok = xs.filter { it.first.ok() }
            val w = ok.sumOf { it.second }
            return if (ok.isEmpty() || w <= 0) Double.NaN else ok.sumOf { it.first * it.second } / w
        }
        fun wmedian(xs: List<Pair<Double, Double>>): Double {
            val ok = xs.filter { it.first.ok() }.sortedBy { it.first }
            if (ok.isEmpty()) return Double.NaN
            val half = ok.sumOf { it.second } / 2
            var acc = 0.0
            for ((v, w) in ok) { acc += w; if (acc >= half) return v }
            return ok.last().first
        }
        fun wmode(xs: List<Pair<Int, Double>>): Int =
            xs.groupBy { it.first }.mapValues { e -> e.value.sumOf { it.second } }.maxByOrNull { it.value }?.key ?: 3

        val w0 = results.map { weight(it.first, 0) }
        val curs = results.map { it.second.current }
        val okCur = curs.indices.filter { curs[it].temp.ok() }
        val cur = base.current.copy(
            temp = wavg(curs.indices.map { curs[it].temp to w0[it] }),
            feels = wavg(curs.indices.map { curs[it].feels to w0[it] }),
            code = wmode(okCur.map { curs[it].code to w0[it] }),
            humidity = wavg(curs.indices.map { curs[it].humidity to w0[it] }),
            windSpeed = wavg(curs.indices.map { curs[it].windSpeed to w0[it] }),
            pressure = wavg(curs.indices.map { curs[it].pressure to w0[it] }),
        )
        val hours = base.hours.map { h ->
            val lead = java.time.Duration.between(now, h.time).toHours().coerceAtLeast(0)
            val same = results.mapNotNull { (id, f) ->
                f.hours.firstOrNull { it.time == h.time }?.takeIf { it.temp.ok() }?.let { it to weight(id, lead) }
            }
            if (same.isEmpty()) h else h.copy(
                temp = wavg(same.map { it.first.temp to it.second }),
                code = wmode(same.map { it.first.code to it.second }),
                precipProb = wavg(same.map { it.first.precipProb to it.second }),
                precip = wavg(same.map { it.first.precip to it.second }),
                wind = wavg(same.map { it.first.wind to it.second }),
                gust = wavg(same.map { it.first.gust to it.second }),
                feels = wavg(same.map { it.first.feels to it.second }),
            )
        }
        val days = base.days.map { d ->
            val lead = java.time.Duration.between(now.toLocalDate().atStartOfDay(), d.date.atStartOfDay()).toHours().coerceAtLeast(0) + 12
            val same = results.mapNotNull { (id, f) ->
                f.days.firstOrNull { it.date == d.date }?.takeIf { it.tMax.ok() }?.let { it to weight(id, lead) }
            }
            if (same.isEmpty()) d else d.copy(
                tMax = wavg(same.map { it.first.tMax to it.second }),
                tMin = wavg(same.map { it.first.tMin to it.second }),
                code = wmode(same.map { it.first.code to it.second }),
                precipProb = wavg(same.map { it.first.precipProb to it.second }),
                precipSum = wmedian(same.map { it.first.precipSum to it.second }),
            )
        }
        // affidabilità: quanto i modelli concordano nelle prossime 48 ore (temperatura e pioggia sì/no)
        var sdSum = 0.0; var sdN = 0; var rainDis = 0; var rainN = 0
        for (h in base.hours.take(48)) {
            val same = results.mapNotNull { (_, f) -> f.hours.firstOrNull { it.time == h.time } }
            val temps = same.map { it.temp }.filter { it.ok() }
            if (temps.size >= 2) {
                val mean = temps.average()
                sdSum += kotlin.math.sqrt(temps.sumOf { (it - mean) * (it - mean) } / temps.size); sdN++
            }
            val rains = same.map { it.precip }.filter { it.ok() }
            if (rains.size >= 2) {
                rainN++
                if (rains.any { it >= 0.3 } && rains.any { it < 0.1 }) rainDis++
            }
        }
        val spread = if (sdN > 0) sdSum / sdN else Double.NaN
        val dis = if (rainN > 0) rainDis.toDouble() / rainN else 0.0
        val conf = when {
            results.size < 2 || !spread.ok() -> -1
            spread < 1.5 && dis < 0.15 -> 2
            spread > 3.0 || dis > 0.35 -> 0
            else -> 1
        }
        Forecast(cur, hours, days, "Multimodello (${results.size} modelli)", System.currentTimeMillis(), base.localNow, conf, spread, base.todayPast)
    }

    /** Temperatura e cielo attuali di ogni fonte, per la pagina "Fonte dati". */
    suspend fun compareAll(place: Place): Map<String, Pair<Double, Int>?> = coroutineScope {
        if (FakeWeather.isFake(place)) return@coroutineScope emptyMap<String, Pair<Double, Int>?>()
        Sources.free.filter { Sources.covers(it.id, place.lat, place.lon) }.map { s ->
            async(Dispatchers.IO) {
                s.id to try {
                    val f = if (s.kind == SourceKind.METNO) metno(place) else openMeteo(place, s.model, s.short, days = 1).forecast
                    f.current.temp to f.current.code
                } catch (e: Exception) { null }
            }
        }.awaitAll().toMap()
    }

    suspend fun airQuality(place: Place): AirQuality? = withContext(Dispatchers.IO) {
        if (FakeWeather.isFake(place)) return@withContext FakeWeather.air()
        try {
            val url = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=${fmt(place.lat)}&longitude=${fmt(place.lon)}" +
                "&current=european_aqi,pm2_5,pm10&timezone=auto"
            val c = JSONObject(Net.get(url)).getJSONObject("current")
            AirQuality(c.d("european_aqi"), c.d("pm2_5"), c.d("pm10"))
        } catch (e: Exception) { null }
    }

    /** Polline (Open-Meteo / CAMS, solo Europa): null se non disponibile o fuori stagione per tutti i tipi. */
    suspend fun pollen(place: Place): Pollen? = withContext(Dispatchers.IO) {
        if (FakeWeather.isFake(place)) return@withContext FakeWeather.pollen()
        try {
            val url = "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=${fmt(place.lat)}&longitude=${fmt(place.lon)}" +
                "&current=alder_pollen,birch_pollen,grass_pollen,mugwort_pollen,olive_pollen,ragweed_pollen&timezone=auto"
            val c = JSONObject(Net.get(url)).getJSONObject("current")
            val p = Pollen(c.d("alder_pollen"), c.d("birch_pollen"), c.d("grass_pollen"), c.d("mugwort_pollen"), c.d("olive_pollen"), c.d("ragweed_pollen"))
            if (p.top() == null) null else p
        } catch (e: Exception) { null }
    }

    /** Mare (Open-Meteo Marine): null per le località lontane dal mare. */
    suspend fun marine(place: Place): Marine? = withContext(Dispatchers.IO) {
        if (FakeWeather.isFake(place)) return@withContext FakeWeather.marine()
        try {
            val url = "https://marine-api.open-meteo.com/v1/marine?latitude=${fmt(place.lat)}&longitude=${fmt(place.lon)}" +
                "&current=wave_height,wave_period,wave_direction,sea_surface_temperature&timezone=auto"
            val c = JSONObject(Net.get(url)).getJSONObject("current")
            val m = Marine(c.d("wave_height"), c.d("wave_period"), c.d("wave_direction"), c.d("sea_surface_temperature"))
            if (!m.waveHeight.ok() && !m.seaTemp.ok()) null else m
        } catch (e: Exception) { null }
    }

    suspend fun searchPlaces(query: String): List<Place> = withContext(Dispatchers.IO) {
        // località di prova: solo scrivendo il nome per intero
        if (query.trim().equals(FakeWeather.place.name, ignoreCase = true)) return@withContext listOf(FakeWeather.place)
        // "Piano Battaglia (PA)" si cerca come "Piano Battaglia"
        val text = query.replace(Regex("\\(.*?\\)?"), " ").trim().ifEmpty { query.trim() }
        val cities = searchCities(text)
        // contrade, frazioni, rifugi e passi non sono nell'elenco di Open-Meteo: si cercano su OpenStreetMap
        if (text.length < 4 || cities.any { it.name.equals(text, ignoreCase = true) }) return@withContext cities
        // si aspetta che si smetta di scrivere (Nominatim non ammette ricerche a ogni lettera)
        delay(900)
        val osm = try { searchOsm(text) } catch (e: Exception) { if (cities.isEmpty()) throw e else emptyList() }
        osm.filter { o -> cities.none { it.name.equals(o.name, ignoreCase = true) && roughKm(it, o) < 3 } } + cities
    }

    private fun searchOsm(text: String): List<Place> {
        val q = URLEncoder.encode(text, "UTF-8")
        val arr = JSONArray(Net.get("https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=8&accept-language=it&q=$q"))
        return (0 until arr.length()).mapNotNull { i ->
            val r = arr.getJSONObject(i)
            val name = r.optString("name").ifBlank { return@mapNotNull null }
            val a = r.optJSONObject("address")
            val parts = listOf("municipality", "city", "town", "village", "county", "state", "country")
                .mapNotNull { k -> a?.optString(k)?.takeIf { it.isNotBlank() && it != name } }.distinct()
            Place(
                id = "o" + r.optLong("osm_id", r.optLong("place_id")),
                name = name,
                region = parts.joinToString(", "),
                lat = r.optString("lat").toDouble(),
                lon = r.optString("lon").toDouble(),
                cc = a?.optString("country_code").orEmpty().lowercase(),
            )
        }.distinctBy { it.name + it.region }
    }

    private fun searchCities(text: String): List<Place> {
        val q = URLEncoder.encode(text, "UTF-8")
        val o = JSONObject(Net.get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=15&language=it&format=json"))
        val arr = o.optJSONArray("results") ?: return emptyList()
        return (0 until arr.length()).map { i ->
            val r = arr.getJSONObject(i)
            val parts = listOf(r.optString("admin2"), r.optString("admin1"), r.optString("country"))
                .filter { it.isNotBlank() }.distinct()
            Place(
                id = "p" + r.optLong("id", System.nanoTime()),
                name = r.optString("name"),
                region = parts.joinToString(", "),
                lat = r.optDouble("latitude"),
                lon = r.optDouble("longitude"),
                cc = r.optString("country_code").lowercase(),
            )
        }
    }

    // ------------------------------------------------------------------ radar

    data class RadarFrames(val host: String, val frames: List<Pair<Long, String>>)

    suspend fun rainViewer(): RadarFrames = withContext(Dispatchers.IO) {
        val o = JSONObject(Net.get("https://api.rainviewer.com/public/weather-maps.json"))
        val host = o.optString("host", "https://tilecache.rainviewer.com")
        val past = o.getJSONObject("radar").getJSONArray("past")
        RadarFrames(host, (0 until past.length()).map { i ->
            val f = past.getJSONObject(i)
            f.getLong("time") to f.getString("path")
        })
    }

    /** Griglia di punti per la Mappa MLMeteo. values[layer][punto][ora] */
    class Grid(
        val lats: List<Double>,
        val lons: List<Double>,
        val times: List<LocalDateTime>,
        val values: Map<String, List<DoubleArray>>,
    )

    suspend fun grid(
        south: Double, north: Double, west: Double, east: Double, n: Int, model: String,
    ): Grid = withContext(Dispatchers.IO) {
        val lats = (0 until n).map { south + (north - south) * it / (n - 1) }
        val lons = (0 until n).map { west + (east - west) * it / (n - 1) }
        val la = ArrayList<String>(); val lo = ArrayList<String>()
        for (y in lats) for (x in lons) { la += String.format(Locale.US, "%.3f", y); lo += String.format(Locale.US, "%.3f", x) }
        val vars = listOf("precipitation", "temperature_2m", "cloud_cover", "wind_speed_10m", "wind_gusts_10m", "snowfall")
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${la.joinToString(",")}&longitude=${lo.joinToString(",")}" +
            "&hourly=${vars.joinToString(",")}&forecast_days=3&timezone=auto&models=$model"
        val body = Net.get(url, 30000)
        val arr = if (body.trimStart().startsWith("[")) JSONArray(body) else JSONArray().put(JSONObject(body))
        var times: List<LocalDateTime> = emptyList()
        val values = vars.associateWith { ArrayList<DoubleArray>() }
        for (i in 0 until arr.length()) {
            val h = arr.getJSONObject(i).getJSONObject("hourly")
            if (times.isEmpty()) {
                val t = h.getJSONArray("time")
                times = (0 until t.length()).mapNotNull { parseLdt(t.getString(it)) }
            }
            for (v in vars) {
                val a = h.optJSONArray(v)
                values[v]!!.add(DoubleArray(times.size) { a?.d(it) ?: Double.NaN })
            }
        }
        Grid(lats, lons, times, values)
    }
}

/** Nome, regione e paese dalle coordinate (OpenStreetMap Nominatim), se il telefono non ha il geocoder. */
fun reverseName(lat: Double, lon: Double): Triple<String, String, String>? = try {
    val o = JSONObject(Net.get(
        "https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=10&accept-language=it" +
            "&lat=${String.format(Locale.US, "%.4f", lat)}&lon=${String.format(Locale.US, "%.4f", lon)}"
    ))
    val a = o.optJSONObject("address")
    val name = listOf("city", "town", "village", "municipality", "county").firstNotNullOfOrNull { k ->
        a?.optString(k)?.takeIf { it.isNotBlank() }
    } ?: o.optString("name").takeIf { it.isNotBlank() }
    if (name == null) null else Triple(name, a?.optString("state") ?: "", a?.optString("country_code")?.lowercase() ?: "")
} catch (e: Exception) { null }

/** Distanza approssimata in km (per riconoscere la stessa località). */
fun roughKm(a: Place, b: Place): Double = abs(a.lat - b.lat) * 111 + abs(a.lon - b.lon) * 80
