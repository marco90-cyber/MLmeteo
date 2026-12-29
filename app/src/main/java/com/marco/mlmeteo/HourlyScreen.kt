package com.marco.mlmeteo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun HourlyScreen() {
    val c = LocalAppColors.current
    val place = AppState.places.firstOrNull { it.id == HourlyNav.placeId } ?: AppState.places.getOrNull(Nav.page)
    val f = place?.let { AppState.forecasts[it.id] }
    Column(Modifier.fillMaxSize().background(c.bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ora per ora", color = c.ink, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                if (place != null) Text(place.name, color = c.inkDim, fontSize = 14.sp, maxLines = 1)
            }
            RoundButton(Icons.Filled.Close, "Chiudi") { Nav.back() }
        }
        HourlyContent(f)
    }
}
