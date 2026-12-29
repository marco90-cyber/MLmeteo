package com.marco.mlmeteo

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Condivide il meteo di adesso come testo. */
fun shareWeather(place: Place, f: Forecast, fmt: Fmt) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, shareText(place, f, fmt))
    AppState.app.startActivity(Intent.createChooser(send, "Condividi il meteo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
fun DaysCard(place: Place, f: Forecast, fmt: Fmt, count: Int) {
    val c = LocalAppColors.current
    val days = f.days.take(count)
    if (days.isEmpty()) return
    val today = f.localNow.toLocalDate()
    val hourDates = f.hours.map { it.time.toLocalDate() }.toSet()
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
    ) {
        items(days) { d ->
            val (bg, ink) = dayColors(d.code, c.dark)
            val isToday = d.date == today
            val name = if (isToday) "Oggi" else shortDay(d.date)
            Column(
                Modifier.width(PILL_W).clip(Round.m).background(bg)
                    .border(2.dp, if (isToday) c.ink else Color.Transparent, Round.m)
                    .clickable(enabled = d.date in hourDates) { openHourly(place, d.date, list = true) }
                    .padding(vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FitText("$name ${d.date.dayOfMonth}", ink, 12, FontWeight.Bold)
                WeatherIcon(d.code, true, 28.dp, accent = pillAccent(ink), onLight = isLightPill(bg))
                Text(fmt.temp(d.tMax), color = ink, fontSize = TextSize.l, fontWeight = FontWeight.ExtraBold)
                Text(fmt.temp(d.tMin), color = ink.copy(alpha = 0.85f), fontSize = TextSize.xs)
                val rain = fmt.rainShort(d.precipProb, d.precipSum)
                FitText(rain.substringBefore(" · ").ifEmpty { " " }, ink, 12, FontWeight.Normal)
                if (AppState.settings.rainDisplay == "both") FitText(rain.substringAfter(" · ", " "), ink, 12, FontWeight.Normal)
            }
        }
    }
}
