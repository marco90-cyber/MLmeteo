package com.marco.mlmeteo

import android.content.Context
import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.os.Bundle
import android.util.SizeF
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.sin

/**
 * Disegna i widget in tante grandezze e con tempi diversi e li salva come immagini
 * (app/build/anteprime), per controllarli a occhio senza telefono: vedi il workflow "Anteprime widget".
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "it-w411dp-h914dp-xhdpi")
class WidgetPreviewTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val out = File("build/anteprime").apply { mkdirs() }

    private val names = listOf("Palermo", "Piano Battaglia", "San Giovanni la Punta")

    private fun forecast(code: Int, day: Boolean, temp: Double, codes: List<Int>, ageH: Long = 0): Forecast {
        val now = LocalDateTime.now().minusHours(ageH)
        val start = now.truncatedTo(ChronoUnit.HOURS)
        val wet = setOf(53, 61, 63, 65, 73, 95)
        fun mm(c: Int, i: Int) = when (c) { 53 -> 0.3; 61 -> 0.9; 63 -> 2.4 + i % 3; 65 -> 8.0; 73 -> 1.4; 95 -> 6.5; else -> 0.0 }
        fun prob(c: Int, i: Int) = if (c in wet) 55.0 + (i * 13) % 40 else if (c == 3) 15.0 else 0.0
        val hours = (0 until 72).map { i ->
            val c = if (i == 0) code else codes[(i / 3) % codes.size]
            Hour(start.plusHours(i.toLong()), temp + 4 * sin(i / 24.0 * 2 * PI), c, if (day) i % 24 < 7 else i % 24 in 9..18, prob(c, i), mm(c, i), 14.0, 220.0, 31.0, temp - 1)
        }
        val days = (0 until 10).map { i ->
            val c = if (i == 0) code else codes[i % codes.size]
            Day(now.toLocalDate().plusDays(i.toLong()), c, temp + 3 + i % 4, temp - 5 + i % 3, prob(c, i), mm(c, i) * 5,
                now.toLocalDate().plusDays(i.toLong()).atTime(7, 18), now.toLocalDate().plusDays(i.toLong()).atTime(16, 53), 3.0)
        }
        val cur = Current(temp, temp - 2, code, day, 68.0, 9.0, 14.0, 220.0, 31.0, 1016.0, 20000.0, 3.0, 0.0)
        return Forecast(cur, hours, days, "ECMWF", System.currentTimeMillis() - ageH * 3600_000, now)
    }

    private fun save(name: String, b: Bitmap) = File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun shot(name: String, kind: WidgetKind, w: Int, h: Int, f: Forecast?, cfg: WidgetCfg = WidgetCfg(), place: Int = 0) {
        val p = Place("p$place", names[place], "Sicilia", 38.11, 13.36, cc = "it")
        File(ctx.filesDir, "forecasts").deleteRecursively()
        if (f != null) ForecastStore.save(ctx, p.id, f)
        WidgetStore.saveAir(ctx, p.id, 34.0)
        save(name, Widgets.render(WidgetEnv(ctx), kind, cfg, p, w, h).bitmap)
    }

    @Test
    fun disegna() {
        val sun = forecast(1, true, 17.0, listOf(1, 2, 3, 61, 63, 3, 0))
        val rain = forecast(63, true, 11.0, listOf(63, 61, 3, 95, 2, 0))
        val night = forecast(0, false, 8.0, listOf(0, 2, 3, 53))
        val snow = forecast(73, true, -2.0, listOf(73, 3, 2))
        val all = listOf("wind", "humidity", "feels", "uv", "sun", "air", "pressure")
        val m = WidgetKind.WEATHER
        shot("a1_4x1_sole", m, 370, 88, sun)
        shot("a2_2x1_pioggia", m, 180, 88, rain)
        shot("a3_3x1_notte", m, 275, 88, night, place = 2)
        shot("b1_4x2_sole", m, 370, 190, sun)
        shot("b2_4x2_pioggia", m, 370, 190, rain, place = 1)
        shot("b3_2x2_notte", m, 180, 190, night)
        shot("b4_2x2_sole", m, 180, 190, sun, place = 2)
        shot("b5_3x2_neve", m, 275, 190, snow)
        shot("c1_4x3_pioggia", m, 370, 295, rain)
        shot("c2_4x3_notte", m, 370, 295, night, WidgetCfg(extras = all))
        shot("c3_2x3_pioggia", m, 180, 295, rain)
        shot("d1_4x4_sole", m, 370, 400, sun)
        shot("d2_4x4_pioggia", m, 370, 400, rain, WidgetCfg(extras = all))
        shot("d3_4x4_neve", m, 370, 400, snow)
        shot("d4_4x5_notte", m, 370, 505, night, WidgetCfg(extras = all), place = 2)
        shot("e1_trasparente", m, 370, 190, sun, WidgetCfg(opacity = 0, textMode = "light"))
        shot("e2_vecchi_dati", m, 370, 295, forecast(63, true, 11.0, listOf(63, 61, 3, 2, 0), ageH = 7))
        shot("e3_senza_dati", m, 370, 190, null)
        shot("e4_sovrapposto", m, 370, 295, sun, WidgetCfg(overlap = true, sizes = mapOf("currentTemp" to 150, "hoursIcon" to 130, "extras" to 80)))
        shot("e5_grande", m, 370, 400, rain, WidgetCfg(sizes = mapOf("hoursText" to 130, "hoursIcon" to 130, "daysText" to 120, "name" to 130)))
        shot("e6_solo_giorni", m, 370, 190, rain, WidgetCfg(showCurrent = false, showHours = false, extras = emptyList()))
        // ora e data: compaiono solo quando c'è posto per tutto il resto
        val cloudy = forecast(3, true, 10.0, listOf(3, 2, 3, 0))
        val slim = WidgetCfg(showDays = false, showRain = false, extras = listOf("wind", "feels", "sun", "uv", "humidity", "pressure"), sizes = mapOf("hoursIcon" to 75))
        shot("i1_ora_basso", m, 440, 236, cloudy, slim, place = 2)
        shot("i2_ora_alto", m, 440, 368, cloudy, slim, place = 2)
        shot("i3_ora_medio", m, 370, 295, night, slim)
        shot("i4_ora_con_giorni", m, 370, 400, sun, WidgetCfg(showRain = false))
        shot("i5_ora_tutto", m, 370, 560, rain, WidgetCfg(extras = all))
        shot("i6_ora_stretto", m, 180, 400, sun, WidgetCfg(showDays = false, showRain = false, extras = emptyList()), place = 2)
        shot("i7_ora_grande", m, 440, 368, cloudy, slim.copy(sizes = slim.sizes + ("clock" to 130)))
        shot("i8_ora_spenta", m, 440, 368, cloudy, slim.copy(showClock = false), place = 2)
        shot("i9_ora_trasparente", m, 370, 295, night, slim.copy(opacity = 0))
        shot("f1_mini_sole", WidgetKind.MINI, 88, 88, sun)
        shot("f2_mini_notte", WidgetKind.MINI, 88, 88, night)
        shot("f3_mini_2x2", WidgetKind.MINI, 180, 190, rain)
        shot("g1_pioggia_4x2", WidgetKind.RAIN, 370, 190, rain)
        shot("g2_pioggia_2x2", WidgetKind.RAIN, 180, 190, rain)
        shot("g3_pioggia_asciutto", WidgetKind.RAIN, 370, 190, forecast(0, true, 20.0, listOf(0, 1)))
        shot("g4_pioggia_4x1", WidgetKind.RAIN, 370, 88, rain)
    }

    /** Il widget vero, con i tasti e le zone per i tocchi, come lo mostra il launcher (verticale e orizzontale). */
    @Test
    fun widgetCompleto() {
        androidx.work.WorkManager.initialize(ctx, androidx.work.Configuration.Builder().build())
        val place = Place("p9", "Palermo", "Sicilia", 38.11, 13.36, cc = "it")
        Prefs.savePlaces(ctx, listOf(place))
        ForecastStore.save(ctx, place.id, forecast(63, true, 11.0, listOf(63, 61, 3, 95, 2, 0)))
        WidgetStore.saveAlertLevel(ctx, place.id, listOf(FakeWeather.alerts()[1]))
        val m = AppWidgetManager.getInstance(ctx)
        for ((name, cls, kind) in listOf(
            Triple("h1_completo", WidgetMedium::class.java, WidgetKind.WEATHER),
            Triple("h2_completo_pioggia", WidgetRain::class.java, WidgetKind.RAIN),
        )) {
            val id = shadowOf(m).createWidget(cls, R.layout.widget_image)
            m.updateAppWidgetOptions(id, Bundle().apply {
                putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(370f, 190f), SizeF(640f, 120f)))
            })
            assertEquals(2, Widgets.sizesDp(ctx, m, id, kind).size)
            Widgets.update(ctx, m, id, kind)
            val v = shadowOf(m).getViewFor(id)
            val refresh = v.findViewById<View>(R.id.widget_refresh)
            assertEquals(View.VISIBLE, refresh.visibility)
            assertTrue(v.findViewById<View>(R.id.widget_image).contentDescription.startsWith("Palermo"))
            run {
                val w = 370; val h = 190
                val d = ctx.resources.displayMetrics.density
                val pw = (w * d).toInt(); val ph = (h * d).toInt()
                v.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY))
                v.layout(0, 0, pw, ph)
                val b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
                v.draw(android.graphics.Canvas(b))
                save(name, b)
            }
        }
    }

    /** L'orologio vero sopra l'immagine: c'è nel widget alto, non in quello basso; aggiornando non si raddoppia. */
    @Test
    fun orologio() {
        val place = Place("p8", "San Giovanni la Punta", "Sicilia", 37.58, 15.09, cc = "it")
        Prefs.savePlaces(ctx, listOf(place))
        ForecastStore.save(ctx, place.id, forecast(3, true, 10.0, listOf(3, 2, 3, 0)))
        val m = AppWidgetManager.getInstance(ctx)
        val slim = WidgetCfg(showDays = false, showRain = false, extras = listOf("wind", "feels", "sun", "uv", "humidity", "pressure"), sizes = mapOf("hoursIcon" to 75))
        for ((name, h, cfg) in listOf(
            Triple("l1_orologio_basso", 236, slim), Triple("l2_orologio_alto", 368, slim),
            Triple("l3_orologio_trasparente", 368, slim.copy(opacity = 0, textMode = "light")),
        )) {
            val id = shadowOf(m).createWidget(WidgetMedium::class.java, R.layout.widget_image)
            WidgetStore.save(ctx, id, cfg)
            m.updateAppWidgetOptions(id, Bundle().apply {
                putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, arrayListOf(SizeF(440f, h.toFloat())))
            })
            // finti launcher e sistema aggiornano anche loro il widget, su un altro thread: si aspetta che finiscano
            val idle = java.util.concurrent.CountDownLatch(1)
            Widgets.background(ctx) { idle.countDown() }
            assertTrue(idle.await(60, java.util.concurrent.TimeUnit.SECONDS))
            repeat(2) { Widgets.update(ctx, m, id, WidgetKind.WEATHER) }
            val v = shadowOf(m).getViewFor(id)
            val box = v.findViewById<android.view.ViewGroup>(R.id.widget_clock)
            assertEquals(if (h > 300) View.VISIBLE else View.GONE, box.visibility)
            assertEquals(if (h > 300) 1 else 0, box.childCount)
            val d = ctx.resources.displayMetrics.density
            val pw = (440 * d).toInt(); val ph = (h * d).toInt()
            v.measure(View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, pw, ph)
            val b = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
            v.draw(android.graphics.Canvas(b))
            save(name, b)
            if (h > 300) {
                val hh = v.findViewById<android.widget.TextView>(R.id.clock_hours).text.toString()
                assertTrue("ora: $hh", hh.length == 2 && hh.toInt() in 0..23)
            }
        }
    }

    /** Dati di 7 ore fa: "Ora" deve essere davvero adesso. */
    @Test
    fun datiVecchi() {
        val f = forecast(63, true, 11.0, listOf(63, 61, 3, 2, 0), ageH = 7).untilNow()
        assertEquals(LocalDateTime.now().truncatedTo(ChronoUnit.HOURS), f.hours.first().time)
        assertEquals(f.hours.first().temp, f.current.temp, 0.01)
        assertEquals(LocalDateTime.now().toLocalDate(), f.days.first().date)
    }
}
