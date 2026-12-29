package com.marco.mlmeteo

/** Elementi della Home, nell'ordine predefinito. */
enum class HomeItem(val id: String, val title: String, val locked: Boolean = false, val small: Boolean = false) {
    ALERTS("alerts", "Allerte meteo"),
    MAIN("main", "Card principale", locked = true),
    DAYPARTS("dayparts", "Fasce della giornata"),
    TIMELINE("timeline", "Oggi, ora per ora"),
    SOURCE("source", "Fonte dei dati", locked = true),
    HOURS("hours", "Prossime ore e giorni"),
    GRAPH("graph", "Grafico temperatura"),
    RAINCHART("rainchart", "Grafico pioggia"),
    TREND("trend", "Tendenza dei prossimi giorni"),
    RADAR("radar", "Radar in miniatura"),
    HUMIDITY("humidity", "Umidità", small = true),
    WIND("wind", "Vento", small = true),
    RAIN("rain", "Pioggia", small = true),
    UV("uv", "Indice UV", small = true),
    PRESSURE("pressure", "Pressione", small = true),
    VISIBILITY("visibility", "Visibilità", small = true),
    AIR("air", "Qualità dell'aria", small = true),
    MOON("moon", "Luna", small = true),
    POLLEN("pollen", "Polline", small = true),
    SEA("sea", "Mare", small = true),
    CONFIDENCE("confidence", "Affidabilità previsione", small = true),
    SUN("sun", "Sole (alba e tramonto)");

    companion object {
        fun byId(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** Ordine iniziale della Home. */
val DefaultHomeOrder: List<String> by lazy {
    val top = listOf(HomeItem.ALERTS, HomeItem.MAIN, HomeItem.DAYPARTS, HomeItem.TIMELINE, HomeItem.HOURS, HomeItem.TREND, HomeItem.SOURCE)
    (top + HomeItem.entries.filter { it !in top }).map { it.id }
}

data class Settings(
    val sourceId: String = "ecmwf",
    val radarModel: String = "icon2i",
    /** Luminosità della mappa, 30..100 %. */
    val mapBrightness: Int = 100,
    val icon2iHours: Int = 12,
    /** Animazioni della card principale: "once" (all'apertura), "always", "icons", "off". */
    val animations: String = "once",
    /** Stile dell'interfaccia: "material", "fluent", "glass". */
    val uiStyle: String = "material",
    val showLightning: Boolean = false,
    val useWallpaper: Boolean = true,
    val manualColor: Long = 0xFFA9A6FF,
    val mode: String = "auto",
    val weatherTint: Boolean = false,
    /** Tutta la grafica cambia colore in base al meteo (e alla notte). */
    val weatherColors: Boolean = true,
    /** Consiglio su cosa indossare nelle fasce della giornata. */
    val clothingTips: Boolean = false,
    val iconSet: Int = 1,
    val homeOrder: List<String> = DefaultHomeOrder,
    val hidden: Set<String> = emptySet(),
    val daysCount: Int = 10,
    val tempUnit: String = "C",
    val windUnit: String = "kmh",
    val rainUnit: String = "mm",
    val pressureUnit: String = "hpa",
    val visUnit: String = "km",
    val clock24: Boolean = true,
    val rainDisplay: String = "prob",
    val useGps: Boolean = true,
    val mainPlaceId: String = "gps",
    val apiKeys: Map<String, String> = emptyMap(),
    // notifiche e aggiornamento in background
    val notifAlerts: Boolean = true,
    val alertMinLevel: Int = 1,
    /** Allerte calcolate dalla previsione: vento forte e pioggia forte. */
    val alertWind: Boolean = true,
    val alertRain: Boolean = true,
    val notifRain: Boolean = true,
    val notifMorning: Boolean = true,
    /** Orario della previsione del mattino, in minuti dalla mezzanotte (8:00). */
    val morningMinutes: Int = 8 * 60,
    val notifAfternoon: Boolean = true,
    val afternoonMinutes: Int = 13 * 60,
    val notifEvening: Boolean = true,
    val eveningMinutes: Int = 18 * 60,
    val notifNight: Boolean = true,
    val nightMinutes: Int = 22 * 60,
    val notifStatus: Boolean = false,
    val quietNight: Boolean = true,
    /** Avvisi con soglia personale, per codice di [PersonalRule]; quelli mai toccati mancano (= spenti). */
    val personal: Map<String, RuleState> = emptyMap(),
    val updateFreq: Int = 60,
    val wifiOnly: Boolean = false,
) {
    /** Ordine completo: aggiunge in fondo eventuali elementi nuovi. */
    fun orderedItems(): List<HomeItem> {
        val list = homeOrder.mapNotNull { HomeItem.byId(it) }.distinct().toMutableList()
        // la barra del sole nasce sotto le fasce, anche se l'ordine è stato cambiato
        val parts = list.indexOf(HomeItem.DAYPARTS)
        if (HomeItem.TIMELINE !in list && parts >= 0) list.add(parts + 1, HomeItem.TIMELINE)
        // elementi nuovi: al loro posto predefinito
        HomeItem.entries.forEachIndexed { i, item -> if (item !in list) list.add(i.coerceAtMost(list.size), item) }
        return list
    }
    fun visible(item: HomeItem) = item.locked || item.id !in hidden
}

