package com.marco.mlmeteo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

fun currentPlace(): Place? = AppState.places.let { it.getOrNull(Nav.page) ?: it.firstOrNull() }

@Composable
fun SourcesScreen() {
    val c = LocalAppColors.current
    val s = AppState.settings
    val fmt = Fmt(s)
    val place = currentPlace()
    var compare by remember { mutableStateOf<Map<String, Pair<Double, Int>?>?>(null) }
    LaunchedEffect(place?.id) {
        if (place != null) compare = try { WeatherRepo.compareAll(place) } catch (e: Exception) { emptyMap() }
    }
    fun pick(id: String) {
        AppState.update { it.copy(sourceId = id) }
    }
    Page("Fonte dati") {
        Hint("La fonte scelta vale per tutte le località." + (place?.let { " Temperature attuali a ${it.name}." } ?: ""))

        val cons = compare?.filterKeys { it in Sources.consensusMembers }?.values?.filterNotNull()?.map { it.first }?.takeIf { it.isNotEmpty() }?.average()
        Row(
            Modifier.fillMaxWidth().uiCard(if (s.sourceId == "consensus") c.accentContainer.copy(alpha = 0.5f) else c.card)
                .clickable { pick("consensus") }.padding(horizontal = 8.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = s.sourceId == "consensus", onClick = { pick("consensus") })
            Column(Modifier.weight(1f)) {
                Text("Multimodello", color = c.ink, fontSize = TextSize.m, fontWeight = FontWeight.Bold)
                Text("Media pesata di ECMWF, AIFS, ICON, ItaliaMeteo, Météo-France e Met Office: nelle prime 48 ore pesano di più i modelli ad alta risoluzione, poi ECMWF", color = c.inkDim, fontSize = TextSize.s)
            }
            Text(cons?.let { fmt.temp(it) } ?: "", color = c.ink, fontSize = TextSize.xl, modifier = Modifier.padding(end = 8.dp))
        }

        SectionTitle("Gratuite, senza chiave")
        Group {
            Sources.free.filter { place == null || Sources.covers(it.id, place.lat, place.lon) }.forEachIndexed { i, src ->
                if (i > 0) Divider()
                val v = compare?.get(src.id)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable { pick(src.id) }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.sourceId == src.id, onClick = { pick(src.id) })
                    Column(Modifier.weight(1f)) {
                        Text(src.name, color = c.ink, fontSize = TextSize.m)
                        Text(
                            when {
                                compare == null -> src.area
                                v == null -> "Non disponibile qui"
                                else -> conditionText(v.second)
                            },
                            color = c.inkDim, fontSize = TextSize.s,
                        )
                    }
                    when {
                        compare == null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = c.accent)
                        v != null -> {
                            WeatherIcon(v.second, true, 28.dp)
                            Gap(6)
                            Text(fmt.temp(v.first), color = c.ink, fontSize = TextSize.xl, modifier = Modifier.padding(end = 8.dp))
                        }
                    }
                }
            }
        }

        SectionTitle("Con la tua chiave API")
        Group {
            Sources.keyed.forEachIndexed { i, src ->
                if (i > 0) Divider()
                val has = !s.apiKeys[src.id].isNullOrBlank()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(enabled = has) { pick(src.id) }.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = s.sourceId == src.id, onClick = { pick(src.id) }, enabled = has)
                    Column(Modifier.weight(1f)) {
                        Text(src.name, color = c.ink, fontSize = TextSize.m)
                        Text(if (has) "Chiave salvata" else "Inserisci la chiave per usarla", color = c.inkDim, fontSize = TextSize.s)
                    }
                    FilledTonalButton(onClick = { Nav.go(Screen.API_KEYS) }) { Text("Chiave", fontSize = TextSize.s) }
                }
            }
        }
        Hint("Salva la chiave e poi scegli la fonte. Ogni aggiornamento usa le richieste del tuo piano gratuito.")

        SectionTitle("Altri dati")
        Group {
            RadarSourceRow()
            Divider()
            SettingRow("Qualità dell'aria", "Copernicus CAMS (via Open-Meteo)", Icons.Filled.Air)
        }
    }
}

@Composable
fun RadarSourceRow() {
    // il radar è solo quello della Protezione Civile: niente scelta
    SettingRow("Radar", "$RADAR_NAME (Italia)", Icons.Filled.Radar)
}
