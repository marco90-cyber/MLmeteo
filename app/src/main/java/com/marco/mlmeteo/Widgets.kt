package com.marco.mlmeteo

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt

open class BaseWidget(private val kind: WidgetKind) : AppWidgetProvider() {
    /** Lavoro fuori dal thread principale: il sistema tiene vivo il processo finché non è finito. */
    private fun async(context: Context, work: (Context) -> Unit) {
        val pending: PendingResult? = goAsync()
        val app = context.applicationContext
        Widgets.background(app) { try { work(app) } finally { pending?.finish() } }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = async(context) { ctx ->
        val env = WidgetEnv(ctx)
        ids.forEach { Widgets.update(ctx, manager, it, kind, env) }
        if (kind == WidgetKind.RADAR) Widgets.refreshRadarIfOld(ctx)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) = async(context) { ctx ->
        Widgets.update(ctx, manager, id, kind)
        if (kind == WidgetKind.RADAR) Widgets.refreshNow(ctx)
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach { WidgetStore.remove(context, it) }
    }

    /** Backup ripristinato su un telefono nuovo: i widget cambiano numero, le loro impostazioni li seguono. */
    override fun onRestored(context: Context, oldIds: IntArray, newIds: IntArray) = WidgetStore.move(context, oldIds, newIds)

    override fun onEnabled(context: Context) {
        Background.schedule(context)
    }
}

/** Impostazioni, località e previsioni lette una volta sola per tutti i widget di un aggiornamento. */
class WidgetEnv(val ctx: Context) {
    val s: Settings by lazy { Prefs.loadSettings(ctx, withKeys = false) }
    private val places by lazy { Prefs.loadAllPlaces(ctx, s) }
    private val forecasts = HashMap<String, Forecast?>()

    fun place(cfg: WidgetCfg): Place? = places.firstOrNull { it.id == cfg.place } ?: places.pickMain(s)
    @Synchronized
    fun forecast(place: Place?): Forecast? = place?.let { p -> forecasts.getOrPut(p.id) { ForecastStore.load(ctx, p.id)?.untilNow() } }
}

/**
 * Previsione riportata ad adesso: se i dati sono di qualche ora fa, le ore e i giorni già passati spariscono
 * e il "meteo attuale" diventa quello previsto per quest'ora.
 */
fun Forecast.untilNow(): Forecast {
    val now = nowThere()
    val thisHour = now.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
    val left = hours.dropWhile { it.time.isBefore(thisHour) }
    val h = left.firstOrNull() ?: return this
    val old = System.currentTimeMillis() - fetchedAt > 75 * 60_000L
    val cur = if (!old || !h.temp.ok()) current else current.copy(
        temp = h.temp, feels = if (h.feels.ok()) h.feels else h.temp, code = h.code, isDay = h.isDay,
        windSpeed = if (h.wind.ok()) h.wind else current.windSpeed, windGusts = h.gust, windDir = h.windDir, precip = h.precip,
    )
    return copy(current = cur, hours = left, days = days.dropWhile { it.date.isBefore(now.toLocalDate()) }.ifEmpty { days }, localNow = now)
}

/** Widget meteo: si adatta alla grandezza. (Piccolo e grande restano solo per i widget già messi.) */
class WidgetMedium : BaseWidget(WidgetKind.WEATHER)
class WidgetSmall : BaseWidget(WidgetKind.WEATHER)
class WidgetLarge : BaseWidget(WidgetKind.WEATHER)
class WidgetMini : BaseWidget(WidgetKind.MINI)
class WidgetRadar : BaseWidget(WidgetKind.RADAR)
class WidgetRain : BaseWidget(WidgetKind.RAIN)

/**
 * Widget disegnati come immagine, con la stessa grafica, la stessa fonte e gli stessi dati dell'app.
 * Sopra l'immagine ci sono zone trasparenti per i tocchi (parte alta, ore, pioggia, giorni).
 */
object Widgets {
    private val providers = listOf(
        WidgetMedium::class.java to WidgetKind.WEATHER,
        WidgetSmall::class.java to WidgetKind.WEATHER,
        WidgetLarge::class.java to WidgetKind.WEATHER,
        WidgetMini::class.java to WidgetKind.MINI,
        WidgetRadar::class.java to WidgetKind.RADAR,
        WidgetRain::class.java to WidgetKind.RAIN,
    )

    /** I widget si disegnano uno alla volta, mai sul thread principale. */
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun background(ctx: Context, work: () -> Unit) {
        worker.execute { try { work() } catch (e: Exception) { AppLog.init(ctx); AppLog.w("Widget: ${e.message}") } }
    }

    /** Tutti i widget messi: (id, tipo). */
    fun all(ctx: Context): List<Pair<Int, WidgetKind>> {
        val m = AppWidgetManager.getInstance(ctx)
        return providers.flatMap { (cls, k) -> m.getAppWidgetIds(ComponentName(ctx, cls)).map { it to k } }
    }

    fun kindOf(ctx: Context, id: Int): WidgetKind {
        val info = AppWidgetManager.getInstance(ctx).getAppWidgetInfo(id) ?: return WidgetKind.WEATHER
        return providers.firstOrNull { it.first.name == info.provider.className }?.second ?: WidgetKind.WEATHER
    }

    fun updateAll(ctx: Context) {
        val m = AppWidgetManager.getInstance(ctx)
        val env = WidgetEnv(ctx)
        all(ctx).forEach { (id, k) -> update(ctx, m, id, k, env) }
    }

    fun placeFor(ctx: Context, widgetId: Int, cfg: WidgetCfg = WidgetStore.cfg(ctx, widgetId)): Place? = WidgetEnv(ctx).place(cfg)

    /** Località usate dai widget (per aggiornarle in background). */
    fun placeIds(ctx: Context): List<String> {
        val env = WidgetEnv(ctx)
        return all(ctx).filter { !WidgetStore.isRemoved(ctx, it.first) }
            .mapNotNull { env.place(WidgetStore.cfg(ctx, it.first))?.id }.distinct()
    }

    const val ACTION_REFRESH = "com.marco.mlmeteo.WIDGET_REFRESH"

    /** Tocco sull'icona di aggiornamento: scarica subito i dati e ridisegna i widget. */
    fun refreshNow(ctx: Context) {
        // senza rete il lavoro aspetta: "Aggiornamento…" resterebbe scritto per ore
        val online = ctx.getSystemService(android.net.ConnectivityManager::class.java)?.activeNetwork != null
        if (online) {
            ctx.getSharedPreferences("mlmeteo_widgets", Context.MODE_PRIVATE).edit()
                .putLong("refreshing", System.currentTimeMillis()).apply()
            background(ctx) { updateAll(ctx) }
        }
        androidx.work.WorkManager.getInstance(ctx).enqueueUniqueWork(
            "mlmeteo-widget-refresh", androidx.work.ExistingWorkPolicy.REPLACE,
            androidx.work.OneTimeWorkRequestBuilder<UpdateWorker>()
                .setInputData(androidx.work.workDataOf("wait" to true))
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .build(),
        )
    }

    fun refreshRadarIfOld(ctx: Context) {
        val f = RadarWidgetData.frame(ctx)
        if (f == null || System.currentTimeMillis() - f.time > 15 * 60_000) refreshNow(ctx)
    }

    fun refreshDone(ctx: Context) {
        ctx.getSharedPreferences("mlmeteo_widgets", Context.MODE_PRIVATE).edit().remove("refreshing").apply()
    }

    private fun refreshing(ctx: Context): Boolean {
        val t = ctx.getSharedPreferences("mlmeteo_widgets", Context.MODE_PRIVATE).getLong("refreshing", 0)
        return System.currentTimeMillis() - t < 60_000
    }

    /** Dimensioni reali del widget in dp (cambiano quando lo ridimensioni). */
    fun sizeDp(ctx: Context, m: AppWidgetManager, id: Int, kind: WidgetKind): Pair<Int, Int> {
        val opts = m.getAppWidgetOptions(id)
        val portrait = ctx.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            val sizes = opts.getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            if (!sizes.isNullOrEmpty()) {
                val sz = if (portrait) sizes.minByOrNull { it.width }!! else sizes.maxByOrNull { it.width }!!
                if (sz.width > 0 && sz.height > 0) return sz.width.toInt() to sz.height.toInt()
            }
        }
        var w = if (portrait) opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) else opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        var h = if (portrait) opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT) else opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        if (w <= 0) w = defaultSize(kind).first
        if (h <= 0) h = defaultSize(kind).second
        return w to h
    }

    /**
     * Tutte le misure che il launcher può usare per questo widget (verticale, orizzontale, schermo aperto):
     * ognuna ha la sua immagine, così ruotando non si deforma.
     */
    fun sizesDp(ctx: Context, m: AppWidgetManager, id: Int, kind: WidgetKind): List<Pair<Int, Int>> {
        val opts = m.getAppWidgetOptions(id)
        val list = if (Build.VERSION.SDK_INT >= 31) {
            @Suppress("DEPRECATION")
            opts.getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES).orEmpty()
                .map { it.width.toInt() to it.height.toInt() }
        } else listOf(
            opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) to opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
            opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH) to opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
        )
        return list.filter { it.first > 0 && it.second > 0 }.distinct().take(4).ifEmpty { listOf(sizeDp(ctx, m, id, kind)) }
    }

    /** Pixel massimi di ogni immagine: Android limita la memoria totale di un widget a una volta e mezza lo schermo. */
    fun maxPixels(ctx: Context, images: Int): Int {
        val d = ctx.resources.displayMetrics
        return minOf(1_400_000L, d.widthPixels.toLong() * d.heightPixels * 5 / 4 / images.coerceAtLeast(1)).toInt()
    }

    fun defaultSize(kind: WidgetKind) = when (kind) {
        WidgetKind.WEATHER -> 320 to 190
        WidgetKind.MINI -> 80 to 80
        WidgetKind.RADAR -> 320 to 190
        WidgetKind.RAIN -> 320 to 160
    }

    /** Pixel dell'immagine per ogni dp (ridotti se il widget è enorme, per restare sotto i limiti di Android). */
    fun bitmapScale(wDp: Int, hDp: Int, density: Float, maxPx: Int = 1_400_000): Float {
        var scale = density
        while (wDp * scale * hDp * scale > maxPx) scale *= 0.85f
        return scale
    }

    private fun action(ctx: Context, id: Int, what: String, slot: Int): PendingIntent {
        val code = id * 10 + slot
        return when (what) {
            "settings" -> PendingIntent.getActivity(
                ctx, code,
                Intent(ctx, WidgetConfigActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .setData(android.net.Uri.parse("mlmeteo://widget/$id")),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            "refresh" -> PendingIntent.getBroadcast(
                ctx, code, Intent(ctx, WidgetRefreshReceiver::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            else -> PendingIntent.getActivity(
                ctx, code,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .putExtra("open", what),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
    }

    private val zoneViews = listOf(
        "main" to R.id.zone_main, "hours" to R.id.zone_hours, "rain" to R.id.zone_rain, "days" to R.id.zone_days,
    )

    fun update(ctx: Context, m: AppWidgetManager, id: Int, kind: WidgetKind, env: WidgetEnv = WidgetEnv(ctx)) {
        try {
            val sizes = sizesDp(ctx, m, id, kind)
            val maxPx = maxPixels(ctx, sizes.size)
            val views = sizes.map { (w, h) -> views(ctx, id, kind, env, w, h, maxPx) }
            val rv = when {
                views.size == 1 -> views[0]
                Build.VERSION.SDK_INT >= 31 -> RemoteViews(sizes.zip(views).associate { (sz, v) ->
                    android.util.SizeF(sz.first.toFloat(), sz.second.toFloat()) to v
                })
                else -> RemoteViews(views[1], views[0]) // orizzontale, verticale
            }
            m.updateAppWidget(id, rv)
        } catch (e: Exception) {
            AppLog.init(ctx)
            AppLog.w("Widget $kind non disegnato: ${e.message}")
        }
    }

    /** Il widget completo (immagine, zone per i tocchi, tasti) per una misura. */
    private fun views(ctx: Context, id: Int, kind: WidgetKind, env: WidgetEnv, wDp: Int, hDp: Int, maxPx: Int): RemoteViews {
            if (WidgetStore.isRemoved(ctx, id)) return removedViews(env, wDp, hDp)
            val cfg = WidgetStore.cfg(ctx, id)
            val place = env.place(cfg)
            val busy = refreshing(ctx)
            val r = render(env, kind, cfg, place, wDp, hDp, busy, maxPx, live = true)
            val rv = RemoteViews(ctx.packageName, R.layout.widget_image)
            rv.setImageViewBitmap(R.id.widget_image, r.bitmap)
            rv.setContentDescription(R.id.widget_image, spoken(env, place))
            rv.setOnClickPendingIntent(R.id.widget_image, action(ctx, id, cfg.tapMain, 0))
            val dens = ctx.resources.displayMetrics.density
            zoneViews.forEachIndexed { i, (name, viewId) ->
                val z = r.zones.firstOrNull { it.first == name }
                if (z == null || kind != WidgetKind.WEATHER) {
                    rv.setViewVisibility(viewId, View.GONE)
                } else {
                    val px = (z.second * dens).roundToInt().coerceAtLeast(1)
                    rv.setImageViewBitmap(viewId, Bitmap.createBitmap(1, px, Bitmap.Config.ARGB_8888))
                    rv.setViewVisibility(viewId, View.VISIBLE)
                    val what = when (name) { "hours" -> cfg.tapHours; "rain" -> cfg.tapRain; "days" -> cfg.tapDays; else -> cfg.tapMain }
                    rv.setOnClickPendingIntent(viewId, action(ctx, id, what, i + 1))
                }
            }
            // ora e data: un orologio vero di Android sopra l'immagine, così cambia da solo ogni minuto
            rv.removeAllViews(R.id.widget_clock)
            val clock = r.clock
            if (clock != null) {
                rv.addView(R.id.widget_clock, clockViews(ctx, clock))
                rv.setViewPadding(R.id.widget_clock, (clock.left * dens).roundToInt(), (clock.top * dens).roundToInt(), (clock.right * dens).roundToInt(), 0)
            }
            rv.setViewVisibility(R.id.widget_clock, if (clock != null) View.VISIBLE else View.GONE)
            // aggiorna
            val showRefresh = kind != WidgetKind.MINI && wDp >= 140 && hDp >= 56
            val c = colors(env, cfg, env.forecast(place)?.current)
            rv.setOnClickPendingIntent(R.id.widget_refresh, action(ctx, id, "refresh", 6))
            rv.setInt(R.id.widget_refresh, "setColorFilter", (if (busy) c.accent else c.inkDim).toArgb())
            rv.setViewVisibility(R.id.widget_refresh, if (showRefresh) View.VISIBLE else View.GONE)
            // ingranaggio (widget pioggia): apre le impostazioni del widget
            if (kind == WidgetKind.RAIN && showRefresh) {
                val gp = (24 * dens).roundToInt()
                val gb = Bitmap.createBitmap(gp, gp, Bitmap.Config.ARGB_8888)
                drawVector(android.graphics.Canvas(gb), Icons.Filled.Settings, 0f, 0f, gp.toFloat(), c.inkDim.toArgb())
                rv.setImageViewBitmap(R.id.widget_settings, gb)
                rv.setViewVisibility(R.id.widget_settings, View.VISIBLE)
                rv.setOnClickPendingIntent(R.id.widget_settings, action(ctx, id, "settings", 8))
            } else rv.setViewVisibility(R.id.widget_settings, View.GONE)
            // pallino allerta
            val lvl = if (cfg.showAlert && place != null && kind != WidgetKind.RAIN) WidgetStore.alertLevel(ctx, place.id) else 0
            val dotView = if (showRefresh) R.id.widget_alert else R.id.widget_alert2
            val other = if (showRefresh) R.id.widget_alert2 else R.id.widget_alert
            rv.setViewVisibility(other, View.GONE)
            if (lvl > 0) {
                rv.setImageViewBitmap(dotView, alertDot(lvl, (24 * dens).roundToInt()))
                rv.setViewVisibility(dotView, View.VISIBLE)
                rv.setOnClickPendingIntent(dotView, action(ctx, id, "app", 7))
            } else rv.setViewVisibility(dotView, View.GONE)
            return rv
    }

    /** L'orologio del widget: ore e minuti di due colori, giorno e data a destra (o sotto, se è stretto). */
    private fun clockViews(ctx: Context, k: ClockSpec): RemoteViews {
        // l'ombra del testo non si può cambiare da qui: ogni tipo ha il suo layout
        val rv = RemoteViews(ctx.packageName, when {
            !k.shadow -> R.layout.widget_clock
            k.onDark -> R.layout.widget_clock_shadow_dark
            else -> R.layout.widget_clock_shadow_light
        })
        fun set(id: Int, format: String, size: Float, color: Color) {
            rv.setCharSequence(id, "setFormat24Hour", format)
            rv.setCharSequence(id, "setFormat12Hour", format)
            rv.setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, size)
            rv.setTextColor(id, color.toArgb())
        }
        set(R.id.clock_hours, if (k.clock24) "HH" else "h", k.size, k.ink)
        set(R.id.clock_minutes, ":mm", k.size, k.accent)
        set(R.id.clock_weekday, "EEEE", k.daySize, k.ink)
        set(R.id.clock_date, "d MMMM", k.dateSize, k.dim)
        set(R.id.clock_below, "EEE d MMMM", k.dateSize, k.ink)
        rv.setViewVisibility(R.id.clock_side, if (k.below) View.GONE else View.VISIBLE)
        rv.setViewVisibility(R.id.clock_below, if (k.below) View.VISIBLE else View.GONE)
        return rv
    }

    /** Quello che legge TalkBack. */
    private fun spoken(env: WidgetEnv, place: Place?): String {
        val f = env.forecast(place) ?: return "MLMeteo"
        val fmt = Fmt(env.s)
        val d = f.days.firstOrNull()
        return "${place?.name}, ${fmt.temp(f.current.temp)}, ${conditionText(f.current.code, f.current.isDay)}" +
            (if (d != null) ", massima ${fmt.temp(d.tMax)}, minima ${fmt.temp(d.tMin)}" else "")
    }

    /** Widget rimosso dalla pagina Widget: un messaggio e nessun tocco. */
    private fun removedViews(env: WidgetEnv, wDp: Int, hDp: Int): RemoteViews {
        val p = Pen(env, WidgetCfg(opacity = 70), wDp, hDp)
        p.background()
        val t1 = p.text(13f, p.c.ink, true, Paint.Align.CENTER)
        val t2 = p.text(11f, p.c.inkDim, align = Paint.Align.CENTER)
        p.cv.drawText(p.fit(t1, "Widget rimosso", p.w - p.dp(16f)), p.w / 2f, p.h / 2f - p.dp(2f), t1)
        p.cv.drawText(p.fit(t2, "Tienilo premuto per toglierlo", p.w - p.dp(16f)), p.w / 2f, p.h / 2f + p.dp(14f), t2)
        val rv = RemoteViews(env.ctx.packageName, R.layout.widget_image)
        rv.setImageViewBitmap(R.id.widget_image, p.bmp)
        listOf(R.id.zone_main, R.id.zone_hours, R.id.zone_rain, R.id.zone_days, R.id.widget_clock, R.id.widget_alert, R.id.widget_alert2,
            R.id.widget_refresh, R.id.widget_settings).forEach { rv.setViewVisibility(it, View.GONE) }
        return rv
    }

    /** Pallino colorato con il punto esclamativo. */
    fun alertDot(level: Int, px: Int): Bitmap {
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(b)
        cv.drawCircle(px / 2f, px / 2f, px / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
        cv.drawCircle(px / 2f, px / 2f, px / 2f - px * 0.08f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alertColor(level).toArgb() })
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (level == 1) 0xFF3E2723.toInt() else 0xFFFFFFFF.toInt()
            textSize = px * 0.7f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
        }
        cv.drawText("!", px / 2f, px / 2f + px * 0.25f, t)
        return b
    }

    // ------------------------------------------------------------------ colori

    fun colors(env: WidgetEnv, cfg: WidgetCfg, weather: Current? = null): AppColors {
        val ctx = env.ctx; val s = env.s
        val sysDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val appDark = when (s.mode) { "light" -> false; "dark", "amoled" -> true; else -> sysDark }
        val dark = when (cfg.textMode) { "light" -> true; "dark" -> false; else -> appDark }
        val wallpaper = if (Build.VERSION.SDK_INT >= 31) Color(ctx.getColor(android.R.color.system_accent1_200)) else null
        // "Come l'app" con "Colori dal meteo": il widget segue il tempo della sua località
        if (cfg.colorMode == "app" && s.weatherColors && weather != null) {
            val night = !weather.isDay && s.mode != "light" && cfg.textMode == "auto"
            return weatherColors(weather.code, weather.isDay, dark || night, s.mode == "amoled" && dark && cfg.textMode == "auto")
        }
        val accent = when (cfg.colorMode) {
            "wallpaper" -> wallpaper ?: Color(s.manualColor)
            "custom" -> Color(cfg.customColor)
            else -> if (s.useWallpaper && wallpaper != null) wallpaper else Color(s.manualColor)
        }
        val base = buildColors(dark, s.mode == "amoled" && dark && cfg.textMode == "auto", accent, null)
        return if (cfg.colorMode == "custom") base.copy(card = lerp(base.card, Color(cfg.customColor), if (dark) 0.22f else 0.30f)) else base
    }

    private fun icon(code: Int, isDay: Boolean, px: Int, set: Int, c: AppColors, accent: Color = c.accent, onLight: Boolean = !c.dark): Bitmap {
        val ib = Bitmap.createBitmap(px.coerceAtLeast(1), px.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = androidx.compose.ui.graphics.Canvas(ib.asImageBitmap())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, canvas, Size(px.toFloat(), px.toFloat())) {
            drawWeather(skyOf(code), isDay, set, accent, c.ink, onLight = onLight, snow = snowLevel(code))
        }
        return ib
    }

    /** Disegna un'icona Material (vettoriale) sul Canvas di Android. */
    fun drawVector(cv: android.graphics.Canvas, v: ImageVector, x: Float, y: Float, size: Float, color: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.FILL }
        val m = android.graphics.Matrix()
        m.setScale(size / v.viewportWidth, size / v.viewportHeight)
        m.postTranslate(x, y)
        fun walk(g: VectorGroup) {
            for (n in g) when (n) {
                is VectorPath -> {
                    val path = n.pathData.toPath().asAndroidPath()
                    path.transform(m)
                    cv.drawPath(path, p)
                }
                is VectorGroup -> walk(n)
            }
        }
        walk(v.root)
    }

    class Rendered(val bitmap: Bitmap, val zones: List<Pair<String, Float>>, val clock: ClockSpec? = null)

    /** Ora e data nel widget: posizione e grandezze in dp, colori. */
    class ClockSpec(
        val left: Float, val top: Float, val right: Float,
        val size: Float, val daySize: Float, val dateSize: Float,
        /** Widget stretto: la data va sotto l'ora invece che a destra. */
        val below: Boolean,
        val clock24: Boolean, val ink: Color, val accent: Color, val dim: Color, val shadow: Boolean, val onDark: Boolean,
    )

    /** [live] = per il widget vero: l'ora non si disegna nell'immagine, ci pensa l'orologio di Android. */
    fun render(env: WidgetEnv, kind: WidgetKind, cfg: WidgetCfg, place: Place?, wDp: Int, hDp: Int, busy: Boolean = false, maxPx: Int = 1_400_000, live: Boolean = false): Rendered {
        val f = env.forecast(place)
        val p = Pen(env, cfg, wDp, hDp, f?.current, maxPx)
        return when (kind) {
            WidgetKind.WEATHER -> drawWeatherWidget(p, wDp, hDp, place, f, busy, live)
            WidgetKind.MINI -> Rendered(drawMini(p, wDp, hDp, f), emptyList())
            WidgetKind.RADAR -> Rendered(drawRadar(p, wDp, hDp, place, busy), emptyList())
            WidgetKind.RAIN -> Rendered(drawRainWidget(p, wDp, hDp, place, f, busy), emptyList())
        }
    }

    // ------------------------------------------------------------------ disegno: strumenti comuni

    private class Pen(env: WidgetEnv, val cfg: WidgetCfg, wDp: Int, hDp: Int, val weather: Current? = null, maxPx: Int = 1_400_000) {
        val ctx = env.ctx
        val s = env.s
        val c = colors(env, cfg, weather)
        val fmt = Fmt(s)
        val scale = bitmapScale(wDp, hDp, ctx.resources.displayMetrics.density, maxPx)
        val w = (wDp * scale).toInt().coerceAtLeast(10)
        val h = (hDp * scale).toInt().coerceAtLeast(10)
        val bmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        val shadow = cfg.opacity < 60
        fun dp(v: Float) = v * scale
        fun text(size: Float, color: Color, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = dp(size); this.color = color.toArgb(); textAlign = align
            typeface = Typeface.create(Typeface.DEFAULT, if (bold) Typeface.BOLD else Typeface.NORMAL)
            // con lo sfondo trasparente il testo ha un'ombra per restare leggibile
            if (shadow) setShadowLayer(dp(3f), 0f, dp(1f), if (c.dark) 0xAA000000.toInt() else 0x99FFFFFF.toInt())
        }
        fun fit(p: Paint, t: String, maxW: Float): String {
            if (p.measureText(t) <= maxW) return t
            var x = t
            while (x.length > 1 && p.measureText("$x…") > maxW) x = x.dropLast(1)
            return "$x…"
        }
        /** Rimpicciolisce il testo (fino a [min] sp) finché entra; solo dopo lo taglia. */
        fun shrink(p: Paint, t: String, maxW: Float, min: Float): String {
            val wide = p.measureText(t)
            if (wide > maxW && wide > 0) p.textSize = maxOf(dp(min), p.textSize * maxW / wide)
            return fit(p, t, maxW)
        }
        /** Numeri grandi, come nella Home. */
        fun heavy(size: Float, color: Color, align: Paint.Align = Paint.Align.LEFT) = text(size, color, true, align).apply {
            typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        }
        /** Trasparenza scelta per il widget, applicata a un colore (le parti in rilievo restano un po' più piene). */
        fun faded(color: Color, min: Int = 40) = color.copy(alpha = color.alpha * maxOf(cfg.opacity, min) / 100f)
        fun background() {
            val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
            val r = dp(cfg.corner.toFloat())
            val alpha = cfg.opacity / 100f
            val top = c.card.copy(alpha = c.card.alpha * alpha)
            val bottom = lerp(c.card, c.accent, if (c.dark) 0.14f else 0.07f).copy(alpha = c.card.alpha * alpha)
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF000000.toInt()
                shader = android.graphics.LinearGradient(0f, 0f, w * 0.4f, h.toFloat(), top.toArgb(), bottom.toArgb(), android.graphics.Shader.TileMode.CLAMP)
            }
            cv.drawRoundRect(rect, r, r, bg)
            if (weather != null && cfg.opacity > 0) {
                cv.save()
                cv.clipPath(Path().apply { addRoundRect(rect, r, r, Path.Direction.CW) })
                sky(weather, alpha)
                cv.restore()
            }
        }
        /** Disegno leggero dietro ai dati: sole, stelle, nuvole, pioggia o neve. */
        private fun sky(now: Current, alpha: Float) {
            val kind = skyOf(now.code)
            fun paint(color: Int, a: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; this.alpha = (255 * a * alpha).toInt().coerceIn(0, 255) }
            val side = minOf(w, h).toFloat()
            val white = 0xFFFFFFFF.toInt()
            if (kind == Sky.CLEAR || kind == Sky.PARTLY) {
                if (now.isDay) {
                    val sun = 0xFFFFC64A.toInt()
                    cv.drawCircle(w * 0.88f, 0f, side * 0.62f, paint(sun, 0.16f))
                    cv.drawCircle(w * 0.88f, 0f, side * 0.38f, paint(sun, 0.18f))
                } else {
                    for (i in 0 until 16) {
                        val x = ((i * 73 + 29) % 100) / 100f * w
                        val y = ((i * 41 + 7) % 100) / 100f * h * 0.6f
                        cv.drawCircle(x, y, dp(if (i % 3 == 0) 1.4f else 0.9f), paint(white, 0.28f))
                    }
                }
            }
            if (kind != Sky.CLEAR) {
                val cloud = paint(white, if (c.dark) 0.05f else 0.24f)
                fun puff(x: Float, y: Float, s: Float) {
                    val path = Path().apply {
                        addCircle(x, y, s * 0.55f, Path.Direction.CW)
                        addCircle(x + s * 0.65f, y - s * 0.3f, s * 0.7f, Path.Direction.CW)
                        addCircle(x + s * 1.35f, y, s * 0.55f, Path.Direction.CW)
                        addRect(x, y, x + s * 1.35f, y + s * 0.55f, Path.Direction.CW)
                    }
                    cv.drawPath(path, cloud)
                }
                puff(w * 0.58f, side * 0.16f, side * 0.2f)
            }
            if (kind == Sky.RAIN || kind == Sky.DRIZZLE || kind == Sky.STORM) {
                val drop = paint(if (c.dark) 0xFF9CC4FF.toInt() else 0xFF2F78C8.toInt(), 0.17f).apply { strokeWidth = dp(1.5f); strokeCap = Paint.Cap.ROUND }
                for (i in 0 until 26) {
                    val x = ((i * 61 + 13) % 100) / 100f * w
                    val y = ((i * 37 + 3) % 100) / 100f * h * 0.6f
                    cv.drawLine(x, y, x - dp(3f), y + dp(9f), drop)
                }
            }
            if (kind == Sky.SNOW) {
                for (i in 0 until 26) {
                    val x = ((i * 53 + 17) % 100) / 100f * w
                    val y = ((i * 31 + 11) % 100) / 100f * h
                    cv.drawCircle(x, y, dp(2f), paint(white, 0.6f))
                }
            }
        }
        /** Riquadro con gli angoli arrotondati; [stroke] disegna solo il bordo. */
        fun box(l: Float, t: Float, r: Float, b: Float, color: Color, radius: Float, stroke: Boolean = false) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color.toArgb()
                if (stroke) { style = Paint.Style.STROKE; strokeWidth = dp(2f) }
            }
            cv.drawRoundRect(RectF(l, t, r, b), dp(radius), dp(radius), paint)
        }
        fun pill(l: Float, t: Float, r: Float, b: Float, color: Color) {
            cv.drawRoundRect(RectF(l, t, r, b), (b - t) / 2, (b - t) / 2, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color.toArgb() })
        }
    }

    // ------------------------------------------------------------------ widget meteo

    /** "↑20° ↓12°": massima e minima di oggi. */
    private fun range(p: Pen, d: Day) = "↑${p.fmt.temp(d.tMax)}  ↓${p.fmt.temp(d.tMin)}"

    /** Orario dell'ultimo aggiornamento sotto il tasto ⟳: rosso se i dati sono vecchi. */
    private fun drawUpdated(p: Pen, f: Forecast, busy: Boolean) {
        val at = localDateTime(f.fetchedAt)
        val hoursOld = (System.currentTimeMillis() - f.fetchedAt) / 3600_000.0
        val txt = when { busy -> "…"; hoursOld >= 20 -> "${at.dayOfMonth}/${at.monthValue}"; else -> p.fmt.time(at) }
        val col = if (!busy && hoursOld > 3) (if (p.c.dark) Color(0xFFFFB4AB) else Color(0xFFB3261E)) else p.c.inkDim
        val tp = p.text(11f, col, hoursOld > 3, Paint.Align.CENTER)
        p.shrink(tp, txt, p.dp(46f), 8f)
        p.cv.drawText(txt, p.w - p.dp(27f), p.dp(50f), tp)
    }

    /**
     * Quanto spazio prende l'orologio. Si misura sui testi più larghi ("mercoledì", "28 settembre"),
     * così la grandezza non cambia da un giorno all'altro. [k] = grandezza scelta, [taken] = dp occupati a destra dai tasti.
     */
    private class ClockPlan(p: Pen, wDp: Int, padDp: Float, k: Float, taken: Float) {
        private val avail = wDp - padDp * 2 - taken
        /** Larghezza dell'ora per ogni dp di grandezza. */
        private val perDp = p.heavy(100f, p.c.ink).measureText("00:00") / p.dp(100f)
        private val sideDp = maxOf(p.text(17f * k, p.c.ink, true).measureText("mercoledì"), p.text(15f * k, p.c.inkDim).measureText("28 settembre")) / p.scale + 14f
        private val fitSide = (avail - sideDp) / perDp
        val below = wDp < 240 || fitSide < 36f * k.coerceAtMost(1f)
        private val fit = if (below) avail / perDp else fitSide
        val daySize = 17f * k
        val dateSize = (if (below) 13f else 15f) * k
        var size = minOf((if (below) 40f else 52f) * k, fit)
        val maxSize = minOf((if (below) 50f else 68f) * k, fit)
        val ok = size >= 20f
        val height: Float get() = if (below) size * 1.06f + dateSize * 1.2f else maxOf(size, 40f)
        /** Ingrandita rispetto allo spazio (sovrapposizione), senza uscire dai bordi. */
        fun drawn(over: Float) = (size * over).coerceAtMost(fit)
    }

    /** Ora e data ferme nell'immagine (anteprima nelle impostazioni), nello stesso punto dell'orologio vero. */
    private fun drawClock(p: Pen, k: ClockSpec) {
        val now = java.time.LocalDateTime.now()
        fun txt(pattern: String) = now.format(java.time.format.DateTimeFormatter.ofPattern(pattern, java.util.Locale.ITALY))
        fun height(x: Paint) = x.fontMetrics.let { it.descent - it.ascent }
        val hp = p.heavy(k.size, k.ink)
        val x = p.dp(k.left); val top = p.dp(k.top); val right = p.w - p.dp(k.right)
        val hh = txt(if (k.clock24) "HH" else "h")
        val base = top - hp.fontMetrics.ascent
        p.cv.drawText(hh, x, base, hp)
        val hw = hp.measureText(hh)
        p.cv.drawText(txt(":mm"), x + hw, base, p.heavy(k.size, k.accent))
        if (k.below) {
            val dp = p.text(k.dateSize, k.ink, true)
            p.cv.drawText(txt("EEE d MMMM"), x, top + height(hp) - dp.fontMetrics.ascent, dp)
        } else {
            val wp = p.text(k.daySize, k.ink, true, Paint.Align.RIGHT)
            val dp = p.text(k.dateSize, k.dim, align = Paint.Align.RIGHT)
            val y = top + (height(hp) - height(wp) - height(dp)) / 2
            p.cv.drawText(txt("EEEE"), right, y - wp.fontMetrics.ascent, wp)
            p.cv.drawText(txt("d MMMM"), right, y + height(wp) - dp.fontMetrics.ascent, dp)
        }
    }

    /**
     * Si adatta alla grandezza. Prima si decide cosa entra (meteo attuale, ore, dati extra, giorni, pioggia;
     * ora e data solo se non tolgono spazio a niente), poi lo spazio che avanza fa crescere le capsule,
     * l'ora, la temperatura e gli spazi tra le parti.
     */
    private fun drawWeatherWidget(p: Pen, wDp: Int, hDp: Int, place: Place?, f: Forecast?, busy: Boolean, live: Boolean): Rendered {
        val cfg = p.cfg; val c = p.c; val fmt = p.fmt; val s = p.s; val w = p.w; val h = p.h; val cv = p.cv
        fun dp(v: Float) = p.dp(v)
        p.background()
        val padDp = if (hDp < 110) 12f else 14f
        val pad = dp(padDp)
        val hasRefresh = wDp >= 140 && hDp >= 56
        val refreshSpace = if (hasRefresh) dp(38f) else 0f
        if (place == null || f == null) {
            val t1 = p.heavy(18f, c.ink); val t2 = p.text(13f, c.inkDim)
            val msg = if (place == null) "Aggiungi una località nell'app" else if (busy) "Aggiornamento…" else "Tocca il tasto in alto per scaricare i dati"
            val mid = h / 2f
            cv.drawText(p.fit(t1, place?.name ?: "MLMeteo", w - pad * 2 - refreshSpace), pad, mid - dp(4f), t1)
            cv.drawText(p.shrink(t2, msg, w - pad * 2 - refreshSpace, 10f), pad, mid + dp(16f), t2)
            return Rendered(p.bmp, listOf("main" to hDp.toFloat()))
        }
        val cur = f.current
        val today = f.days.firstOrNull()
        val tempStr = fmt.temp(cur.temp)
        val cond = conditionText(cur.code, cur.isDay)
        val alertSpace = if (cfg.showAlert && WidgetStore.alertLevel(p.ctx, place.id) > 0) dp(34f) else 0f
        val right = w - pad - refreshSpace - alertSpace
        val ex = extrasFor(p, place, f)
        if (cfg.showUpdated && hasRefresh) drawUpdated(p, f, busy)
        fun heroIcon(x: Float, midY: Float, px: Float) {
            val i = px.toInt().coerceAtLeast(1)
            // il disegno ha un margine interno: si sposta un po' a sinistra per allinearsi al testo
            cv.drawBitmap(icon(cur.code, cur.isDay, i, s.iconSet, c), x - px * 0.08f, midY - px / 2, null)
        }

        // ---------------- una riga sola (altezza sotto i 110 dp)
        if (hDp < 110) {
            val stacked = wDp < 240 // stretto: massima e minima sotto la temperatura
            val mid = h / 2f
            val ic = minOf(h - dp(20f), dp(62f), w * 0.3f) * cfg.size("currentIcon").coerceAtMost(1.3f)
            heroIcon(pad, mid, ic)
            val x = pad + ic * 0.92f + dp(8f)
            val showRange = today != null && hDp >= 62
            val tp = p.heavy((hDp * if (stacked) 0.38f else 0.48f).coerceIn(20f, 46f) * cfg.size("currentTemp").coerceAtMost(1.3f), c.ink)
            if (stacked) {
                p.shrink(tp, tempStr, w - x - pad - refreshSpace, 16f)
                val cap = tp.textSize * 0.72f
                val base = if (showRange) mid + (cap - dp(17f)) / 2 else mid + cap / 2
                cv.drawText(tempStr, x, base, tp)
                if (showRange) { val rp = p.text(12f, c.inkDim, true); cv.drawText(p.shrink(rp, range(p, today!!), w - x - dp(8f), 9f), x, base + dp(17f), rp) }
                return Rendered(p.bmp, listOf("main" to hDp.toFloat()))
            }
            cv.drawText(tempStr, x, mid + tp.textSize * 0.36f, tp)
            val tx = x + tp.measureText(tempStr) + dp(14f)
            var avail = right - tx
            val exN = ((avail - dp(130f)) / dp(80f)).toInt().coerceIn(0, minOf(2, ex.size))
            ex.take(exN).forEachIndexed { i, (iv, v) ->
                val x0 = right - (exN - i) * dp(80f) + dp(8f)
                drawVector(cv, iv, x0, mid - dp(9f), dp(18f), c.accent.toArgb())
                val ep = p.text(13f, c.ink)
                cv.drawText(p.shrink(ep, v, dp(50f), 9f), x0 + dp(22f), mid + dp(5f), ep)
            }
            avail -= exN * dp(80f)
            if (avail > dp(50f)) {
                val lines = ArrayList<Pair<String, Paint>>()
                lines += place.name to p.heavy(16f * cfg.size("name").coerceAtMost(1.3f), c.ink)
                lines += cond to p.text(13f * cfg.size("condition").coerceAtMost(1.3f), c.inkDim)
                if (showRange && hDp >= 74) lines += range(p, today!!) to p.text(13f, c.ink, true)
                drawLines(p, lines, tx, mid, avail)
            }
            return Rendered(p.bmp, listOf("main" to hDp.toFloat()))
        }

        // ---------------- piano
        // con la sovrapposizione lo spazio si divide come se tutto fosse al 100% e la grandezza scelta si applica solo al disegno
        val ov = cfg.overlap
        fun plan(key: String) = if (ov) 1f else cfg.size(key)
        fun over(key: String) = if (ov) cfg.size(key) else 1f
        val narrow = wDp < 240
        val sHero = maxOf(plan("currentIcon"), plan("currentTemp"))
        /** Nome e meteo attuale, per un'altezza di [height] dp; [top] = sono in cima, accanto al tasto ⟳. */
        class Head(height: Float, top: Boolean) {
            val titled = narrow || height >= 380f || !cfg.showCurrent // il nome ha una riga tutta sua
            val nameSp = (if (narrow) 17f else if (titled) 21f else 17f) * plan("name")
            val condSp = (if (titled && !narrow) 15f else 13f) * plan("condition")
            val titleDp = if (!titled) 0f else maxOf(nameSp + 8f, if (top && hasRefresh && cfg.showUpdated && narrow) 40f else 0f)
            val heroDp = if (!cfg.showCurrent) 0f else if (narrow) 50f * sHero else maxOf(58f * sHero, nameSp.takeIf { !titled }?.let { it + condSp + 22f } ?: 0f)
            val underDp = if (narrow && cfg.showCurrent) condSp + 6f + (if (today != null) 18f else 0f) else 0f
            val total = titleDp + heroDp + underDp
        }
        val g = 8f

        // capsule delle ore e dei giorni: compatte, oppure complete con le righe di dettaglio
        class Item(val label: String, val code: Int, val isDay: Boolean, val temp: String, val min: String?, val details: List<String>)
        fun columns(ts: Float, isz: Float) = ((w - pad * 2 + dp(5f)) / dp(45f * maxOf(ts, isz * 0.8f, 1f) + 5f)).toInt().coerceIn(3, 12)
        fun rainLines(prob: Double, mm: Double) = fmt.rainShort(prob, mm).split(" · ").filter { it.isNotEmpty() }
        val hIs = plan("hoursIcon"); val hTs = plan("hoursText"); val dIs = plan("daysIcon"); val dTs = plan("daysText")
        val hourItems = if (!cfg.showHours) emptyList() else f.hours.take(columns(hTs, hIs)).mapIndexed { i, x ->
            if (i == 0) Item("Ora", cur.code, cur.isDay, tempStr, null, rainLines(x.precipProb, x.precip))
            else Item(fmt.hourLabel(x.time), x.code, x.isDay, fmt.temp(x.temp), null, rainLines(x.precipProb, x.precip))
        }
        val todayDate = f.localNow.toLocalDate()
        val dayItems = if (!cfg.showDays) emptyList() else f.days.take(columns(dTs, dIs)).map { d ->
            Item(if (d.date == todayDate) "Oggi" else "${shortDay(d.date)} ${d.date.dayOfMonth}", d.code, true, fmt.temp(d.tMax), fmt.temp(d.tMin), rainLines(d.precipProb, d.precipSum))
        }
        fun smallDp(isz: Float, ts: Float) = 23f + 20.5f * ts + 24f * isz
        fun detailRows(items: List<Item>) = (items.maxOfOrNull { it.details.size } ?: 0) + (if (items.any { it.min != null }) 1 else 0)
        fun fullDp(items: List<Item>, isz: Float, ts: Float) = 27f + 22.5f * ts + 28f * isz + 15f * ts * detailRows(items)

        // ora e data: solo se tutto quello che hai scelto ci sta lo stesso. Il conto non guarda il tempo che fa
        // (pioggia contata sempre come se ci fosse), altrimenti l'orologio apparirebbe e sparirebbe da un giorno all'altro
        val sEx = plan("extras"); val stripDp = 27f * sEx
        val clock = if (cfg.showClock) ClockPlan(p, wDp, padDp, plan("clock"), (w - pad - right) / p.scale + 6f).takeIf { k ->
            val below = hDp - k.height - g
            var need = Head(below, false).total
            if (cfg.showHours) need += 27f + 22.5f * hTs + 28f * hIs + 15f * hTs * rainLines(80.0, 5.0).size + g
            if (ex.isNotEmpty()) need += stripDp + g
            if (cfg.showDays) need += smallDp(dIs, dTs) + g
            if (cfg.showRain) need += 34f + 34f * plan("rain") + g
            k.ok && below - padDp * 2 >= need
        } else null
        val head = if (clock != null) Head(hDp - clock.height - g, false) else Head(hDp.toFloat(), true)
        val titled = head.titled; val nameSp = head.nameSp; val condSp = head.condSp; val titleDp = head.titleDp; val underDp = head.underDp
        var heroDp = head.heroDp
        var free = hDp - padDp * 2 - head.total - (if (clock != null) clock.height + g else 0f)

        // cosa entra, in ordine di importanza
        fun take(want: Float): Boolean = (free >= want + g).also { if (it) free -= want + g }
        var hoursDp = if (hourItems.isNotEmpty() && take(smallDp(hIs, hTs))) smallDp(hIs, hTs) else 0f
        // dati extra: una striscia (o due) con gli elementi distribuiti
        val exPaint = p.text(13f * sEx, c.ink, true)
        val exRows = ArrayList<List<Pair<ImageVector, String>>>()
        run {
            var row = ArrayList<Pair<ImageVector, String>>(); var used = dp(12f)
            for (e in ex) {
                val need = dp(16f * sEx + 5f + 12f) + exPaint.measureText(e.second)
                if (used + need > w - pad * 2 && row.isNotEmpty()) { exRows += row; row = ArrayList(); used = dp(12f) }
                row += e; used += need
            }
            if (row.isNotEmpty()) exRows += row
        }
        var strips = if (exRows.isNotEmpty() && take(stripDp)) 1 else 0
        var daysDp = if (dayItems.isNotEmpty() && take(smallDp(dIs, dTs))) smallDp(dIs, dTs) else 0f
        val hrs = f.hours.take(24)
        val wet = hrs.any { it.precip.orZero() >= 0.1 || it.precipProb.orZero() >= 20 }
        var rainDp = 0f
        if (cfg.showRain && hrs.size > 1) {
            val want = if (wet) 34f + 34f * plan("rain") else 18f
            if (take(want)) rainDp = want
        }
        // con l'orologio la seconda striscia non deve togliere i dettagli alle ore
        val keep = if (clock != null && hoursDp > 0) fullDp(hourItems, hIs, hTs) - hoursDp else 0f
        if (strips == 1 && exRows.size > 1 && free >= stripDp + g + keep && take(stripDp)) strips = 2
        // lo spazio che avanza: capsule complete, poi temperatura più grande, poi grafico più alto
        fun grow(now: Float, to: Float): Float = if (now > 0 && to > now && free >= to - now) { free -= to - now; to } else now
        val hoursFull = hoursDp > 0 && grow(hoursDp, fullDp(hourItems, hIs, hTs)).let { val ok = it > hoursDp; hoursDp = it; ok }
        val daysFull = daysDp > 0 && grow(daysDp, fullDp(dayItems, dIs, dTs)).let { val ok = it > daysDp; daysDp = it; ok }
        if (clock != null) { val from = clock.height; clock.size = minOf(clock.maxSize, clock.size + free * 0.35f); free -= clock.height - from }
        if (heroDp > 0) { val more = minOf(free * 0.5f, heroDp * 0.45f); heroDp += more; free -= more }
        if (rainDp > 0 && wet) { val more = minOf(free * 0.6f, 50f); rainDp += more; free -= more }
        val parts = listOf(hoursDp, daysDp, rainDp).count { it > 0 } + strips + (if (clock != null) 1 else 0)
        val gap = dp(g + (free / (parts + 1)).coerceIn(0f, 10f))
        free -= (gap / p.scale - g) * parts

        val zones = ArrayList<Pair<String, Float>>()
        var zoneStart = 0f
        fun closeZone(name: String, yPx: Float) {
            val end = yPx / p.scale
            if (end > zoneStart) { zones += name to (end - zoneStart); zoneStart = end }
        }

        // ---------------- ora e data
        var y = pad
        var spec: ClockSpec? = null
        if (clock != null) {
            val k = over("clock"); val size = clock.drawn(k)
            val digits = dp(if (clock.below) clock.size else clock.height) // altezza in cui si centra l'ora
            val fm = p.heavy(size, c.ink).fontMetrics
            // con certi cieli l'accento è quasi uguale al testo: i minuti prendono allora il grigio del testo secondario
            val near = maxOf(kotlin.math.abs(c.accent.red - c.ink.red), kotlin.math.abs(c.accent.green - c.ink.green), kotlin.math.abs(c.accent.blue - c.ink.blue)) < 0.16f
            spec = ClockSpec(
                left = padDp, top = (y + digits / 2 - (fm.descent - fm.ascent) / 2) / p.scale, right = (w - right) / p.scale + 6f,
                size = size, daySize = clock.daySize * k, dateSize = clock.dateSize * k, below = clock.below,
                clock24 = s.clock24, ink = c.ink, accent = if (near) c.inkDim else c.accent, dim = c.inkDim, shadow = p.shadow, onDark = c.dark,
            )
            if (!live) drawClock(p, spec)
            y += dp(clock.height) + gap
        }
        // sotto l'orologio il nome non ha più il tasto ⟳ accanto
        val nameRight = if (clock != null) w - pad else right

        // ---------------- nome e meteo attuale
        // quello che resta centra il contenuto; con il nome in alto lo spazio va sotto il titolo
        val slack = dp((free / 2).coerceAtLeast(0f))
        if (!titled) y += slack
        if (titled) {
            val np = p.heavy(nameSp * over("name"), c.ink)
            val t = if (ov) place.name else p.shrink(np, place.name, nameRight - pad, 13f)
            cv.drawText(t, pad, y + dp(nameSp) * 0.9f, np)
            y += dp(titleDp) + slack
        }
        if (cfg.showCurrent) {
            val hh = dp(heroDp)
            var ic = hh * plan("currentIcon") / sHero
            val tp = p.heavy(heroDp * 0.95f * plan("currentTemp") / sHero, c.ink)
            // a destra della temperatura servono almeno 96 dp per il testo
            val room = if (narrow) w - pad * 2 else (if (titled) w - pad else nameRight) - pad - dp(110f)
            val need = ic * 0.92f + dp(8f) + tp.measureText(tempStr)
            if (need > room) { val k = (room / need).coerceAtLeast(0.4f); ic *= k; tp.textSize *= k }
            val tx = pad + ic * 0.92f + dp(8f)
            val after = tx + tp.measureText(tempStr) + dp(14f)
            tp.textSize *= over("currentTemp")
            val mid = y + hh / 2
            heroIcon(pad - ic * (over("currentIcon") - 1) / 2, mid, ic * over("currentIcon"))
            cv.drawText(tempStr, tx, mid + tp.textSize * 0.36f, tp)
            if (!narrow) {
                val lines = ArrayList<Pair<String, Paint>>()
                if (!titled) lines += place.name to p.heavy(nameSp * over("name"), c.ink)
                lines += cond to p.text(condSp * over("condition"), if (titled) c.ink else c.inkDim, titled)
                if (today != null) lines += range(p, today) to p.text(if (titled) 15f else 14f, c.ink, true)
                if (titled && cur.feels.ok()) lines += "Percepita ${fmt.temp(cur.feels)}" to p.text(13f, c.inkDim)
                drawLines(p, lines, after, mid, (if (titled) w - pad else nameRight) - after)
            }
            y += hh
            if (narrow) {
                val cp = p.text(condSp * over("condition"), c.inkDim)
                cv.drawText(p.shrink(cp, cond, w - pad * 2, 10f), pad, y + dp(condSp + 2f), cp)
                if (today != null) cv.drawText(range(p, today), pad, y + dp(condSp + 20f), p.text(14f, c.ink, true))
                y += dp(underDp)
            }
        }

        // ---------------- dati extra
        for (r in 0 until strips) {
            val row = exRows[r]
            y += gap
            val k = over("extras"); val sh = dp(stripDp)
            p.pill(pad, y, w - pad, y + sh, p.faded(c.card2.copy(alpha = 0.75f)))
            val ep = p.text(13f * sEx * k, c.ink, true); val isz = dp(16f * sEx * k)
            // ognuno prende la larghezza del suo testo e lo spazio che resta si divide in parti uguali
            val wide = row.map { isz + dp(5f) + ep.measureText(it.second) }
            val space = (w - pad * 2 - dp(12f) - wide.sum()) / row.size
            var x0 = pad + dp(6f) + space / 2
            row.forEachIndexed { i, (iv, v) ->
                drawVector(cv, iv, x0, y + (sh - isz) / 2, isz, c.accent.toArgb())
                cv.drawText(v, x0 + isz + dp(5f), y + sh / 2 + ep.textSize * 0.36f, ep)
                x0 += wide[i] + space
            }
            y += sh
        }
        closeZone("main", y + gap / 2)

        // stessa grafica della Home: fondo col colore del tempo, la prima con il bordo
        fun pills(items: List<Item>, full: Boolean, heightDp: Float, isz0: Float, ts0: Float, isz: Float, ts: Float) {
            val sp5 = dp(5f)
            val colW = (w - pad * 2 - sp5 * (items.size - 1)) / items.size
            val inner = colW - dp(4f)
            items.forEachIndexed { i, item ->
                val l = pad + (colW + sp5) * i; val cx = l + colW / 2
                val (bg, ink) = dayColors(item.code, c.dark, item.isDay)
                p.box(l, y, l + colW, y + dp(heightDp), p.faded(bg, 60), if (full) 18f else 15f)
                if (i == 0) p.box(l + dp(1f), y + dp(1f), l + colW - dp(1f), y + dp(heightDp) - dp(1f), c.ink, if (full) 17f else 14f, stroke = true)
                fun line(t: String, base: Float, paint: Paint) = cv.drawText(p.shrink(paint, t, inner, 8f), cx, base, paint)
                var yy = y + dp((if (full) 9f else 7f) + 10f * ts0)
                line(item.label, yy, p.text(12f * ts, ink, true, Paint.Align.CENTER).apply { clearShadowLayer() })
                yy += dp(if (full) 5f else 4f)
                val box = dp((if (full) 28f else 24f) * isz0); val ipx = dp((if (full) 28f else 24f) * isz)
                cv.drawBitmap(icon(item.code, item.isDay, ipx.toInt(), s.iconSet, c, pillAccent(ink) ?: c.accent, isLightPill(bg)), cx - ipx / 2, yy + (box - ipx) / 2, null)
                yy += box + dp((if (full) 5f else 4f) + (if (full) 12.5f else 10.5f) * ts0)
                val tp = p.heavy((if (full) 17f else 15f) * ts, ink, Paint.Align.CENTER).apply { clearShadowLayer() }
                if (!full && item.min != null) {
                    // compatta: massima grande e minima piccola sulla stessa riga
                    val mp = p.text(11f * ts, ink.copy(alpha = 0.85f)).apply { clearShadowLayer() }
                    tp.textAlign = Paint.Align.LEFT
                    var tot = tp.measureText(item.temp) + dp(1f) + mp.measureText(item.min)
                    if (tot > inner) { val k = inner / tot; tp.textSize *= k; mp.textSize *= k; tot = inner }
                    cv.drawText(item.temp, cx - tot / 2, yy, tp)
                    cv.drawText(item.min, cx + tot / 2 - mp.measureText(item.min), yy, mp)
                } else line(item.temp, yy, tp)
                if (full) (listOfNotNull(item.min) + item.details).forEach { t ->
                    yy += dp(15f * ts0)
                    line(t, yy, p.text(12f * ts, ink.copy(alpha = 0.9f), align = Paint.Align.CENTER).apply { clearShadowLayer() })
                }
            }
        }
        if (hoursDp > 0) {
            y += gap
            pills(hourItems, hoursFull, hoursDp, hIs, hTs, hIs * over("hoursIcon"), hTs * over("hoursText"))
            y += dp(hoursDp)
            closeZone("hours", y + gap / 2)
        }

        // ---------------- pioggia delle prossime 24 ore
        if (rainDp > 0) {
            y += gap
            val info = rainSentence(f, fmt, 24)
            val water = if (c.dark) Color(0xFF8CC4FF) else Color(0xFF1565C0)
            if (!wet) {
                drawVector(cv, Icons.Filled.WaterDrop, pad, y + dp(1f), dp(16f), water.toArgb())
                val dp12 = p.text(13f, c.inkDim)
                cv.drawText(p.shrink(dp12, info, w - pad * 2 - dp(22f), 9f), pad + dp(22f), y + dp(14f), dp12)
            } else {
                val tot = p.text(13f, water, true, Paint.Align.RIGHT)
                val totTxt = fmt.rain(hrs.totalRain())
                cv.drawText(totTxt, w - pad, y + dp(12f), tot)
                val tt = p.text(13f, c.ink, true)
                cv.drawText(p.shrink(tt, info, w - pad * 2 - tot.measureText(totTxt) - dp(10f), 9f), pad, y + dp(12f), tt)
                val bottom = y + dp(rainDp - 16f)
                val top = bottom - (bottom - y - dp(19f)) * over("rain")
                rainBars(p, hrs, pad, w - pad, top, bottom)
                val lab = p.text(11f, c.inkDim, align = Paint.Align.CENTER)
                val slot = (w - pad * 2) / hrs.size
                val step = if (wDp >= 300) 4 else 8
                for (i in hrs.indices step step) {
                    lab.textAlign = if (i == 0) Paint.Align.LEFT else Paint.Align.CENTER
                    cv.drawText(if (i == 0) "Ora" else fmt.hourLabel(hrs[i].time), if (i == 0) pad else pad + slot * i + slot / 2, bottom + dp(14f), lab)
                }
            }
            y += dp(rainDp)
            closeZone("rain", y + gap / 2)
        }
        if (daysDp > 0) {
            y += gap
            pills(dayItems, daysFull, daysDp, dIs, dTs, dIs * over("daysIcon"), dTs * over("daysText"))
            y += dp(daysDp)
            closeZone("days", h.toFloat())
        }
        // l'ultima zona arriva fino in fondo
        if (zones.isNotEmpty() && zoneStart < hDp) {
            val last = zones.removeAt(zones.lastIndex)
            zones += last.first to (last.second + hDp - zoneStart)
        }
        return Rendered(p.bmp, zones, spec)
    }

    /** Righe di testo una sotto l'altra, centrate in altezza su [mid]; quelle lunghe si rimpiccioliscono. */
    private fun drawLines(p: Pen, lines: List<Pair<String, Paint>>, x: Float, mid: Float, maxW: Float) {
        val txt = lines.map { (t, paint) -> p.shrink(paint, t, maxW, 11f) }
        val between = p.dp(5f)
        val heights = lines.map { it.second.textSize * 0.86f }
        var y = mid - (heights.sum() + between * (lines.size - 1)) / 2
        lines.forEachIndexed { i, (_, paint) ->
            p.cv.drawText(txt[i], x, y + heights[i] * 0.9f, paint)
            y += heights[i] + between
        }
    }

    /** Valori dei dati extra scelti: (icona, testo). */
    private fun extrasFor(p: Pen, place: Place, f: Forecast): List<Pair<ImageVector, String>> {
        val fmt = p.fmt
        val cur = f.current
        val today = f.days.firstOrNull()
        return p.cfg.extras.mapNotNull { e ->
            when (e) {
                "wind" -> Icons.Filled.Air to fmt.wind(cur.windSpeed)
                "humidity" -> Icons.Filled.WaterDrop to (if (cur.humidity.ok()) "${cur.humidity.roundToInt()}%" else "—")
                "feels" -> Icons.Filled.Thermostat to fmt.temp(cur.feels)
                "uv" -> Icons.Filled.WbSunny to (if (cur.uv.ok()) "UV ${cur.uv.roundToInt()}" else "UV —")
                "sun" -> {
                    val now = f.localNow
                    val rise = today?.sunrise; val set = today?.sunset
                    val txt = when {
                        rise != null && now.isBefore(rise) -> "↑ ${fmt.time(rise)}"
                        set != null && now.isBefore(set) -> "↓ ${fmt.time(set)}"
                        else -> f.days.getOrNull(1)?.sunrise?.let { "↑ ${fmt.time(it)}" } ?: "—"
                    }
                    Icons.Filled.WbTwilight to txt
                }
                "air" -> {
                    val a = WidgetStore.air(p.ctx, place.id)
                    Icons.Filled.Eco to (if (a.ok()) "AQI ${a.roundToInt()}" else "AQI —")
                }
                "pressure" -> Icons.Filled.Speed to fmt.pressure(cur.pressure)
                else -> null
            }
        }
    }

    // ------------------------------------------------------------------ grafico pioggia

    /** La cosa più utile sulla pioggia, in una frase: quando arriva, quando smette o quando torna. */
    private fun rainSentence(f: Forecast, fmt: Fmt, n: Int): String {
        val hrs = f.hours.take(n)
        fun wet(h: Hour) = h.precip.orZero() >= 0.2
        fun day(h: Hour) = if (h.time.toLocalDate() == f.localNow.toLocalDate()) "" else if (h.time.toLocalDate() == f.localNow.toLocalDate().plusDays(1)) "domani " else shortDay(h.time.toLocalDate()).lowercase() + " "
        fun at(h: Hour) = day(h) + fmt.hourLabel(h.time)
        val start = hrs.firstOrNull { wet(it) }
        if (start == null) {
            val max = hrs.maxRainProb() ?: 0.0
            if (max >= 20) return "Possibile pioggia · max ${max.roundToInt()}%"
            val next = f.hours.drop(n).firstOrNull { wet(it) } ?: return "Niente pioggia in arrivo"
            return "Niente pioggia fino a ${at(next)}"
        }
        val what = when (skyOf(start.code)) { Sky.SNOW -> "Neve"; Sky.STORM -> "Temporali"; else -> "Pioggia" }
        if (start === hrs.first()) {
            val stop = f.hours.firstOrNull { !wet(it) } ?: return "$what senza pause"
            return "$what fino alle ${at(stop)}".replace("alle domani ", "a domani ")
        }
        return "$what dalle ${at(start)}".replace("dalle domani ", "da domani ")
    }

    /** Colonnine: chiare = probabilità, piene = millimetri. */
    private fun rainBars(p: Pen, hrs: List<Hour>, left: Float, right: Float, top: Float, bottom: Float) {
        val dark = p.c.dark
        val probP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (if (dark) 0x3D8CC4FF else 0x331565C0) }
        val mmP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF000000.toInt()
            shader = android.graphics.LinearGradient(0f, top, 0f, bottom, if (dark) 0xFF9CD0FF.toInt() else 0xFF1565C0.toInt(),
                if (dark) 0xFF4A95EE.toInt() else 0xFF3E97F0.toInt(), android.graphics.Shader.TileMode.CLAMP)
        }
        val slot = (right - left) / hrs.size
        val maxMm = hrs.rainScale()
        val rad = minOf(slot * 0.35f, p.dp(4f))
        hrs.forEachIndexed { i, x ->
            val l = left + slot * i + slot * 0.12f; val r = l + slot * 0.76f
            val pr = (x.precipProb.orZero() / 100 * (bottom - top)).toFloat().coerceAtLeast(p.dp(2f))
            p.cv.drawRoundRect(RectF(l, bottom - pr, r, bottom), rad, rad, probP)
            val v = x.precip.orZero()
            if (v >= 0.05) p.cv.drawRoundRect(RectF(l, bottom - (v / maxMm * (bottom - top)).toFloat().coerceAtLeast(p.dp(3f)), r, bottom), rad, rad, mmP)
        }
    }

    /** Pioggia nelle prossime ore: la frase, il totale e il grafico; più è largo, più ore mostra. */
    private fun drawRainWidget(p: Pen, wDp: Int, hDp: Int, place: Place?, f: Forecast?, busy: Boolean): Bitmap {
        val c = p.c; val cv = p.cv; val w = p.w; val h = p.h; val fmt = p.fmt
        fun dp(v: Float) = p.dp(v)
        p.background()
        val pad = dp(14f)
        if (place == null || f == null || f.hours.size < 2) {
            val tp = p.text(14f, c.ink, true)
            cv.drawText(p.shrink(tp, if (busy) "Aggiornamento…" else "Pioggia: tocca il tasto in alto", w - pad * 2 - dp(76f), 9f), pad, h / 2f + dp(5f), tp)
            return p.bmp
        }
        val water = if (c.dark) Color(0xFF8CC4FF) else Color(0xFF1565C0)
        val buttons = if (wDp >= 140 && hDp >= 56) dp(76f) else 0f // ⟳ e ingranaggio
        val low = hDp < 120
        // basso: testo a sinistra e grafico a destra; altrimenti testo sopra e grafico sotto
        val side = if (low && wDp >= 260) (w * 0.4f) else 0f
        val left = pad + side
        val n = (((w - pad - left) / p.scale) / 12f).toInt().coerceIn(6, 24)
        val hrs = f.hours.take(n)
        val total = hrs.totalRain()
        val maxProb = hrs.maxRainProb()
        val wet = total >= 0.1 || (maxProb ?: 0.0) >= 20
        val say = rainSentence(f, fmt, n)
        val nums = (if (total >= 0.1) fmt.rain(total) else "0 mm") + (maxProb?.let { " · ${it.roundToInt()}%" } ?: "")

        fun hourLabels(x0: Float, base: Float) {
            val slot = (w - pad - x0) / hrs.size
            val step = when { hrs.size > 16 -> 4; hrs.size > 8 -> 3; else -> 2 }
            val lab = p.text(11f, c.inkDim)
            for (i in hrs.indices step step) {
                lab.textAlign = if (i == 0) Paint.Align.LEFT else Paint.Align.CENTER
                val t = if (i == 0) "Ora" else fmt.hourLabel(hrs[i].time)
                val x = if (i == 0) x0 else x0 + slot * i + slot / 2
                if (i > 0 && x + lab.measureText(t) / 2 > w - dp(4f)) break
                cv.drawText(t, x, base, lab)
            }
        }
        if (low) {
            val textW = if (side > 0) side - dp(10f) else w - pad * 2 - buttons
            val lines = arrayListOf(place.name to p.heavy(15f, c.ink), say to p.text(13f, c.inkDim))
            if (hDp >= 74) lines += nums to p.text(14f, water, true)
            // la frase può andare su due righe
            if (side > 0 && lines[1].second.measureText(say) > textW) {
                val words = say.split(' '); var k = words.size
                while (k > 1 && lines[1].second.measureText(words.take(k).joinToString(" ")) > textW) k--
                lines[1] = words.take(k).joinToString(" ") to lines[1].second
                if (k < words.size) lines.add(2, words.drop(k).joinToString(" ") to p.text(13f, c.inkDim))
            }
            drawLines(p, lines, pad, h / 2f, textW)
            if (side > 0) {
                val bottom = h - dp(24f)
                rainBars(p, hrs, left, w - pad, minOf(dp(42f), bottom - dp(18f)), bottom)
                hourLabels(left, h - dp(9f))
            }
            return p.bmp
        }
        val np = p.heavy(16f, c.ink)
        cv.drawText(p.shrink(np, place.name, w - pad * 2 - buttons, 12f), pad, pad + dp(15f), np)
        if (!wet) {
            // asciutto: niente grafico vuoto
            val mid = (h + dp(34f)) / 2
            val ic = minOf(dp(46f), h * 0.24f)
            drawVector(cv, Icons.Filled.WbSunny, (w - ic) / 2, mid - ic - dp(2f), ic, Color(0xFFF5A623).toArgb())
            val tp = p.text(15f, c.ink, true, Paint.Align.CENTER)
            cv.drawText(p.shrink(tp, say, w - pad * 2, 10f), w / 2f, mid + dp(20f), tp)
            return p.bmp
        }
        val wide = wDp >= 260
        val sp = p.text(13f, c.inkDim); val tot = p.text(14f, water, true)
        val top: Float
        if (wide) {
            cv.drawText(p.shrink(sp, say, w - pad * 2 - buttons, 10f), pad, pad + dp(33f), sp)
            tot.textAlign = Paint.Align.RIGHT
            cv.drawText(nums, w - pad, pad + dp(43f), tot)
            top = pad + dp(52f)
        } else {
            cv.drawText(p.shrink(sp, say, w - pad * 2, 10f), pad, pad + dp(37f), sp)
            cv.drawText(p.shrink(tot, nums, w - pad * 2, 10f), pad, pad + dp(55f), tot)
            top = pad + dp(64f)
        }
        val bottom = h - pad - dp(15f)
        if (bottom - top < dp(20f)) return p.bmp
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.ink.copy(alpha = 0.10f).toArgb(); strokeWidth = dp(1f) }
        listOf(0f, 0.5f, 1f).forEach { val yy = top + (bottom - top) * it; cv.drawLine(pad, yy, w - pad, yy, line) }
        rainBars(p, hrs, pad, w - pad, top, bottom)
        hourLabels(pad, bottom + dp(14f))
        return p.bmp
    }

    // ------------------------------------------------------------------ mini 1×1

    private fun drawMini(p: Pen, wDp: Int, hDp: Int, f: Forecast?): Bitmap {
        val c = p.c
        p.background()
        val side = minOf(p.w, p.h).toFloat()
        if (f == null) {
            p.cv.drawText("—", p.w / 2f, p.h / 2f + p.dp(8f), p.text(22f, c.ink, true, Paint.Align.CENTER))
            return p.bmp
        }
        val ic = (side * 0.48f).toInt()
        val tSize = (minOf(wDp, hDp) * 0.29f).coerceIn(13f, 46f)
        val today = f.days.firstOrNull()?.takeIf { minOf(wDp, hDp) >= 90 }
        val total = ic + p.dp(tSize) + (if (today != null) p.dp(15f) else 0f)
        val top = (p.h - total) / 2f
        p.cv.drawBitmap(icon(f.current.code, f.current.isDay, ic, p.s.iconSet, c), (p.w - ic) / 2f, top, null)
        p.cv.drawText(p.fmt.temp(f.current.temp), p.w / 2f, top + ic + p.dp(tSize * 0.92f), p.heavy(tSize, c.ink, Paint.Align.CENTER))
        if (today != null) p.cv.drawText(range(p, today), p.w / 2f, top + ic + p.dp(tSize + if (minOf(wDp, hDp) >= 130) 18f else 13f), p.text(if (minOf(wDp, hDp) >= 130) 14f else 11f, c.inkDim, true, Paint.Align.CENTER))
        return p.bmp
    }

    // ------------------------------------------------------------------ radar

    private val darkMap = ColorMatrixColorFilter(DarkMapMatrix)

    /** Mappa centrata sulla località con l'ultima immagine del radar. Più è grande, più zona mostra. */
    private fun drawRadar(p: Pen, wDp: Int, hDp: Int, place: Place?, busy: Boolean): Bitmap {
        val ctx = p.ctx; val cfg = p.cfg
        val c = p.c; val cv = p.cv; val w = p.w; val h = p.h
        val clip = Path().apply { addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), p.dp(cfg.corner.toFloat()), p.dp(cfg.corner.toFloat()), Path.Direction.CW) }
        cv.save()
        cv.clipPath(clip)
        cv.drawColor(c.card.toArgb())
        if (place == null) {
            cv.restore()
            cv.drawText("Aggiungi una località", p.dp(16f), p.dp(30f), p.text(13f, c.ink))
            return p.bmp
        }
        // tessere della mappa
        val z = RadarWidgetData.tileZoom(p.scale)
        val world = 256.0 * (1 shl z)
        val k = (1 shl (z - RadarWidgetData.BASE_ZOOM)).toDouble() // pixel di mappa per dp
        val pxPerMap = p.scale / k // pixel dell'immagine per pixel di mappa
        val cx = lonToX(place.lon) * world; val cy = latToY(place.lat) * world
        val left = cx - (w / pxPerMap) / 2; val topM = cy - (h / pxPerMap) / 2
        val tilePaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { if (c.dark) colorFilter = darkMap }
        var missing = 0
        val n = 1 shl z
        val tx0 = (left / 256).toInt(); val tx1 = ((left + w / pxPerMap) / 256).toInt()
        val ty0 = (topM / 256).toInt(); val ty1 = ((topM + h / pxPerMap) / 256).toInt()
        for (ty in ty0..ty1) for (tx in tx0..tx1) {
            val bm = RadarWidgetData.tile(ctx, z, ((tx % n) + n) % n, ty.coerceIn(0, n - 1))
            val dx = ((tx * 256 - left) * pxPerMap).toFloat(); val dy = ((ty * 256 - topM) * pxPerMap).toFloat()
            val size = (256 * pxPerMap).toFloat()
            if (bm != null) cv.drawBitmap(bm, null, RectF(dx, dy, dx + size, dy + size), tilePaint) else missing++
        }
        // radar
        val fr = if (FakeWeather.isFake(place)) FakeWeather.radar().last { !it.forecast }.let { RadarWidgetData.Cached(it.time, it.q) }
            else RadarWidgetData.frame(ctx)
        val inside = DpcRadar.contains(place.lat, place.lon)
        if (fr != null) {
            val gw = DpcRadar.W; val gh = DpcRadar.H
            val gx0 = lonToX(DpcRadar.WEST); val gx1 = lonToX(DpcRadar.EAST)
            val gy0 = latToY(DpcRadar.NORTH); val gy1 = latToY(DpcRadar.SOUTH)
            val step = 2 // un pixel ogni 2 (poi ingrandito): più veloce e già morbido
            val ow = (w + step - 1) / step; val oh = (h + step - 1) / step
            val px = IntArray(ow * oh)
            for (j in 0 until oh) {
                val my = (topM + (j * step + 0.5) / pxPerMap) / world
                val gj = ((my - gy0) / (gy1 - gy0) * gh).toInt()
                if (gj !in 0 until gh) continue
                for (i in 0 until ow) {
                    val mx = (left + (i * step + 0.5) / pxPerMap) / world
                    val gi = ((mx - gx0) / (gx1 - gx0) * gw).toInt()
                    if (gi !in 0 until gw) continue
                    px[j * ow + i] = DpcRadar.colorOf(fr.q[gj * gw + gi].toInt())
                }
            }
            val ov = Bitmap.createBitmap(px, ow, oh, Bitmap.Config.ARGB_8888)
            cv.drawBitmap(ov, null, RectF(0f, 0f, (ow * step).toFloat(), (oh * step).toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        // posizione
        cv.drawCircle(w / 2f, h / 2f, p.dp(7f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
        cv.drawCircle(w / 2f, h / 2f, p.dp(5f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c.accent.toArgb() })
        cv.restore()
        // località
        if (hDp >= 100 && wDp >= 140) {
            val np = p.heavy(13f, c.ink)
            val name = p.fit(np, place.name, w - p.dp(90f))
            p.box(p.dp(8f), p.dp(8f), p.dp(28f) + np.measureText(name), p.dp(36f), c.card.copy(alpha = 0.9f), 14f)
            cv.drawText(name, p.dp(18f), p.dp(27f), np)
        }
        // etichetta
        val label = when {
            !inside -> "Radar disponibile solo in Italia"
            fr == null || missing > 0 && busy -> if (busy) "Aggiornamento…" else "Tocca ⟳ per scaricare"
            else -> (if (FakeWeather.isFake(place)) "PROVA · " else "") + "Radar " + p.fmt.time(localDateTime(fr.time))
        }
        val tp = p.text(12f, c.ink, true)
        val lw = tp.measureText(label) + p.dp(20f)
        p.pill(p.dp(8f), h - p.dp(34f), p.dp(8f) + lw, h - p.dp(8f), c.card.copy(alpha = 0.85f))
        cv.drawText(label, p.dp(18f), h - p.dp(16f), tp)
        return p.bmp
    }
}

/** Riceve il tocco sull'icona di aggiornamento dei widget. */
class WidgetRefreshReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Widgets.ACTION_REFRESH) Widgets.refreshNow(context)
    }
}
