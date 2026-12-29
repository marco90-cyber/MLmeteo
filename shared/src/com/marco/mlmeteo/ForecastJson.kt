package com.marco.mlmeteo

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime

/** Previsione come JSON, per tenere sul disco gli ultimi dati scaricati. */
object ForecastJson {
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
            Hour(LocalDateTime.parse(h.getString("t")), h.dd("temp"), h.optInt("code", 3), h.optBoolean("day", true), h.dd("pp"), h.dd("pr"),
                if (h.has("ws")) h.dd("ws") else Double.NaN, if (h.has("wd")) h.dd("wd") else Double.NaN, if (h.has("wg")) h.dd("wg") else Double.NaN,
                if (h.has("fl")) h.dd("fl") else Double.NaN)
        }
        val hours = readHours(o.getJSONArray("hours"))
        val past = o.optJSONArray("past")?.let { readHours(it) } ?: emptyList()
        val da = o.getJSONArray("days")
        val days = (0 until da.length()).map { i ->
            val x = da.getJSONObject(i)
            Day(LocalDate.parse(x.getString("d")), x.optInt("code", 3), x.dd("max"), x.dd("min"), x.dd("pp"), x.dd("ps"),
                x.optString("sr").takeIf { it.isNotBlank() }?.let { LocalDateTime.parse(it) },
                x.optString("ss").takeIf { it.isNotBlank() }?.let { LocalDateTime.parse(it) }, x.dd("uv"))
        }
        return Forecast(cur, hours, days, o.optString("source"), o.optLong("at"), LocalDateTime.parse(o.getString("now")),
            o.optInt("cf", -1), if (o.has("sp")) o.dd("sp") else Double.NaN, past)
    }
}
