package com.marco.mlmeteo

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Pianificazione dei lavori in background. */
object Background {
    private const val PERIODIC = "mlmeteo-update"
    private const val MORNING = "mlmeteo-morning"

    fun schedule(ctx: Context) {
        val s = Prefs.loadSettings(ctx, withKeys = false)
        val wm = WorkManager.getInstance(ctx)
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (s.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(s.updateFreq.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, req)
        scheduleMorning(ctx, s)
    }

    fun scheduleMorning(ctx: Context, s: Settings = Prefs.loadSettings(ctx, withKeys = false)) {
        DigestSlots.forEach { (slot, _) -> scheduleDigest(ctx, slot, s) }
    }

    fun scheduleDigest(ctx: Context, slot: String, s: Settings = Prefs.loadSettings(ctx, withKeys = false)) {
        val wm = WorkManager.getInstance(ctx)
        val name = if (slot == "morning") MORNING else "mlmeteo-digest-$slot"
        if (!digestOn(s, slot)) { wm.cancelUniqueWork(name); return }
        val m = digestMinutes(s, slot)
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(LocalTime.of(m / 60, m % 60))
        if (!next.isAfter(now.plusMinutes(1))) next = next.plusDays(1)
        val delay = Duration.between(now, next).toMillis()
        val req = OneTimeWorkRequestBuilder<MorningWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setInputData(androidx.work.workDataOf("slot" to slot))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, req)
    }
}

/** Ogni 30–180 minuti: aggiorna previsioni, allerte, widget e notifiche. */
class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    companion object {
        /** Un solo aggiornamento alla volta: periodico e tasto ⟳ del widget non scaricano più gli stessi dati in parallelo. */
        private val running = kotlinx.coroutines.sync.Mutex()
    }

    override suspend fun doWork(): Result {
        // il tasto ⟳ aspetta il suo turno: se rinunciasse, il widget resterebbe fermo su "Aggiornamento…"
        if (inputData.getBoolean("wait", false)) running.lock() else if (!running.tryLock()) return Result.success()
        try { return update() } finally { running.unlock(); Widgets.refreshDone(applicationContext) }
    }

    private suspend fun update(): Result {
        val ctx = applicationContext
        AppLog.init(ctx)
        AppLog.d("Aggiornamento in background")
        val s = Prefs.loadSettings(ctx)
        // posizione aggiornata anche ad app chiusa (serve il permesso "Consenti sempre")
        if (s.useGps && Locator.hasBackground(ctx)) try { Locator.update(ctx) } catch (e: Exception) { }
        val places = Prefs.loadAllPlaces(ctx, s)
        val main = places.pickMain(s)
        if (main == null) {
            try { RadarWidgetData.prepare(ctx) } catch (e: Exception) { }
            Widgets.refreshDone(ctx); Widgets.updateAll(ctx); return Result.success()
        }
        val wanted = (Widgets.placeIds(ctx) + main.id).toSet()
        val source = Sources.byId(s.sourceId)
        for (p in places.filter { it.id in wanted }) {
            try {
                val f = WeatherRepo.forecast(p, source, s.apiKeys)
                ForecastStore.save(ctx, p.id, f)
                if (p.id == main.id) Notify.statusBar(ctx, p, f, s)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // lavoro interrotto dal sistema: non è un errore, si riprova al prossimo giro
            } catch (e: Exception) { AppLog.e("Background: previsione ${p.name} non riuscita", e) }
        }
        // allerte e qualità dell'aria per i widget, radar per il widget radar
        var mainAir: AirQuality? = null
        for (p in places.filter { it.id in wanted }) {
            try { WidgetStore.saveAlertLevel(ctx, p.id, AlertsRepo.forPlace(p, f = ForecastStore.load(ctx, p.id), s = s)) } catch (e: Exception) { }
            try { WeatherRepo.airQuality(p)?.let { WidgetStore.saveAir(ctx, p.id, it.aqi); if (p.id == main.id) mainAir = it } } catch (e: Exception) { }
        }
        try { RadarWidgetData.prepare(ctx) } catch (e: Exception) { AppLog.w("Widget radar: ${e.message}") }
        Widgets.refreshDone(ctx)
        Widgets.updateAll(ctx)
        if (s.notifAlerts) try { Notify.alerts(ctx, main, AlertsRepo.forPlace(main, force = true, f = ForecastStore.load(ctx, main.id), s = s), s) } catch (e: Exception) { }
        ForecastStore.load(ctx, main.id)?.let { Notify.personal(ctx, main, it, mainAir, s) }
        if (s.notifRain) try { Notify.rainSoon(ctx, main, s) } catch (e: Exception) { }
        return Result.success()
    }
}

/** Previsione all'orario scelto (mattino, pomeriggio, sera o notte), poi si riprogramma per il giorno dopo. */
class MorningWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val s = Prefs.loadSettings(ctx)
        val slot = inputData.getString("slot") ?: "morning"
        AppLog.init(ctx)
        AppLog.d("Notifica del giorno: $slot")
        try {
            val main = Prefs.loadAllPlaces(ctx, s).pickMain(s)
            if (main != null && digestOn(s, slot)) {
                val f = try { WeatherRepo.forecast(main, Sources.byId(s.sourceId), s.apiKeys).also { ForecastStore.save(ctx, main.id, it) } }
                    catch (e: Exception) { ForecastStore.load(ctx, main.id) }
                if (f != null) Notify.digest(ctx, main, f, s, slot)
            }
        } finally {
            Background.scheduleDigest(ctx, slot, s)
        }
        return Result.success()
    }
}

object Notify {
    private const val CH_ALERTS = "allerte"
    private const val CH_RAIN = "pioggia"
    private const val CH_PERSONAL = "personali"
    private const val CH_MORNING = "mattino"
    private const val CH_STATUS = "temperatura"
    private const val ID_STATUS = 1
    private const val ID_RAIN = 2
    private const val ID_MORNING = 3
    private const val ID_PERSONAL = 100

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_ALERTS, "Allerte meteo", NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_RAIN, "Pioggia in arrivo", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_PERSONAL, "Avvisi personali", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_MORNING, "Previsioni del giorno", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, "Temperatura nella barra di stato", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
        })
    }

    fun canPost(ctx: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @android.annotation.SuppressLint("MissingPermission")
    private fun post(ctx: Context, id: Int, n: android.app.Notification) {
        if (!canPost(ctx)) return
        createChannels(ctx)
        try { NotificationManagerCompat.from(ctx).notify(id, n) } catch (e: SecurityException) { }
    }

    /** Notifica le allerte nuove (una volta sola per allerta). */
    fun alerts(ctx: Context, p: Place, list: List<Alert>, s: Settings) {
        val sp = ctx.getSharedPreferences("mlmeteo_notif", Context.MODE_PRIVATE)
        val sent = sp.getStringSet("alerts", emptySet())!!.toMutableSet()
        for (a in list.filter { it.level >= s.alertMinLevel && it.id !in sent }) {
            if (quietNow(s) && a.level < 3) continue
            val whenTxt = a.start?.let { "dal " + it.format(DateTimeFormatter.ofPattern("EEE d HH:mm", Locale.ITALY)) } ?: ""
            val n = NotificationCompat.Builder(ctx, CH_ALERTS)
                .setSmallIcon(R.drawable.ic_notify)
                .setColor(alertColor(a.level).toArgb())
                .setContentTitle("${a.title} · ${p.name}")
                .setContentText("${a.area} $whenTxt · ${a.source}")
                .setStyle(NotificationCompat.BigTextStyle().bigText("${a.area} $whenTxt\n${a.detail}\nFonte: ${a.source}"))
                .setContentIntent(openApp(ctx))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            post(ctx, 1000 + (a.id.hashCode() and 0xFFFF), n)
            sent += a.id
        }
        sp.edit().putStringSet("alerts", sent.toList().takeLast(200).toSet()).apply()
    }

    /** Avvisi con le soglie scelte dall'utente: ognuno al massimo una volta al giorno. */
    fun personal(ctx: Context, p: Place, f: Forecast, air: AirQuality?, s: Settings) {
        // senza permesso non si segnano come mandati: arriveranno quando le notifiche saranno attive
        if (quietNow(s) || !canPost(ctx)) return
        val sp = ctx.getSharedPreferences("mlmeteo_notif", Context.MODE_PRIVATE)
        val sent = (sp.getString("personal", "") ?: "").split(',').filter { it.isNotEmpty() }
        val list = personalNotices(f, air, s, sent)
        if (list.isEmpty()) return
        for (a in list) {
            val n = NotificationCompat.Builder(ctx, CH_PERSONAL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("${a.title} · ${p.name}")
                .setContentText(a.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(a.text))
                .setContentIntent(openApp(ctx))
                .setAutoCancel(true)
                .build()
            post(ctx, ID_PERSONAL + a.rule.ordinal, n)
        }
        sp.edit().putString("personal", (sent + list.map { it.key }).takeLast(50).joinToString(",")).apply()
    }

    /** "Pioggia tra X minuti" con i dati ogni 15 minuti; al massimo una volta ogni 3 ore. */
    suspend fun rainSoon(ctx: Context, p: Place, s: Settings) {
        if (quietNow(s)) return
        val sp = ctx.getSharedPreferences("mlmeteo_notif", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - sp.getLong("rainAt", 0) < 3 * 3600_000L) return
        val (title, text) = rainSoonText(p) ?: return
        val n = NotificationCompat.Builder(ctx, CH_RAIN)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build()
        post(ctx, ID_RAIN, n)
        sp.edit().putLong("rainAt", System.currentTimeMillis()).apply()
    }

    fun digest(ctx: Context, p: Place, f: Forecast, s: Settings, slot: String) {
        val (title, body) = dailyDigest(f, s, slot) ?: return
        val n = NotificationCompat.Builder(ctx, CH_MORNING)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSubText(p.name)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .build()
        val id = when (slot) { "afternoon" -> 4; "evening" -> 5; "night" -> 6; else -> ID_MORNING }
        post(ctx, id, n)
    }

    /** Notifica fissa con la temperatura come icona nella barra di stato. */
    fun statusBar(ctx: Context, p: Place, f: Forecast, s: Settings = Prefs.loadSettings(ctx, withKeys = false)) {
        if (!s.notifStatus) { cancelStatus(ctx); return }
        val fmt = Fmt(s)
        val t = fmt.tempValue(f.current.temp).let { if (it.isNaN()) 0 else it.roundToInt() }
        val today = f.days.firstOrNull()
        val n = NotificationCompat.Builder(ctx, CH_STATUS)
            .setSmallIcon(tempIcon(t))
            .setContentTitle("${fmt.temp(f.current.temp)} · ${conditionText(f.current.code, f.current.isDay)}")
            .setContentText("${p.name} · Max ${fmt.temp(today?.tMax ?: Double.NaN)} Min ${fmt.temp(today?.tMin ?: Double.NaN)}")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(openApp(ctx))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        post(ctx, ID_STATUS, n)
    }

    fun cancelStatus(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_STATUS)

    private fun tempIcon(t: Int): IconCompat {
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val text = "$t°"
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = if (text.length <= 3) 72f else 56f
        }
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2
        c.drawText(text, size / 2f, y, paint)
        return IconCompat.createWithBitmap(bmp)
    }
}

/** Posizione GPS letta in background (per widget e notifiche). */
object Locator {
    fun hasBackground(ctx: Context): Boolean {
        val fg = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fg) return false
        return Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    /** Legge la posizione e, se ti sei spostato, aggiorna la località GPS salvata. */
    suspend fun update(ctx: Context) {
        val loc = kotlinx.coroutines.withTimeoutOrNull(25_000) { AppState.currentLocation(ctx) } ?: return
        val old = Prefs.loadGps(ctx)
        val probe = Place("gps", "", "", loc.latitude, loc.longitude, gps = true)
        if (old != null && roughKm(old, probe) < 1.0) return
        val info = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            AppState.cityName(loc.latitude, loc.longitude, ctx) ?: reverseName(loc.latitude, loc.longitude)
        }
        val p = Place(
            "gps", info?.first ?: old?.name ?: "Posizione attuale",
            info?.second?.takeIf { it.isNotBlank() } ?: old?.region ?: "Posizione attuale",
            loc.latitude, loc.longitude, gps = true, cc = info?.third?.takeIf { it.isNotBlank() } ?: old?.cc ?: "",
        )
        Prefs.saveGps(ctx, p)
    }
}
