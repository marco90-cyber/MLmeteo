package com.marco.mlmeteo.desktop

import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.marco.mlmeteo.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.format.DateTimeFormatter

// ------------------------------------------------------------------ Località

/** Ricerca comandabile dall'autoverifica (--selftest). */
object Dbg {
    var query by mutableStateOf("")
    var lastResults: List<Place> = emptyList()
}

@Composable
fun PlacesPage() {
    val c = LocalAppColors.current
    val s = AppState.settings
    val fmt = Fmt(s)
    var query by Dbg::query
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(query) {
        if (query.trim().length < 2) { results = emptyList(); searchError = null; return@LaunchedEffect }
        delay(350)
        searching = true
        var failed = false
        results = try { WeatherRepo.searchPlaces(query.trim()).also { Log.d("Ricerca '${query.trim()}': ${it.size} risultati") } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { Log.e("Ricerca '${query.trim()}' non riuscita", e); searchError = e.message ?: "Errore di rete"; emptyList<Place>().also { failed = true } }
        if (!failed) searchError = if (results.isEmpty()) "Nessun risultato" else null
        Dbg.lastResults = results
        searching = false
    }
    Column(Modifier.fillMaxSize()) {
        PageHeader("Località")
        ScrollPage {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                placeholder = { Text("Cerca una città (es. Palermo)") },
            )
            if (searching) Text("Cerco…", color = c.inkDim, fontSize = 13.sp)
            else searchError?.let { Text(it, color = c.inkDim, fontSize = 13.sp) }
            results.forEach { p ->
                Row(
                    Modifier.fillMaxWidth().uiCard().clickable { AppState.addPlace(p); query = "" }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = c.ink, fontSize = 15.sp)
                        Text(p.region, color = c.inkDim, fontSize = 12.sp)
                    }
                    Text("Aggiungi", color = c.accent, fontSize = 14.sp)
                }
            }
            Text("Le tue località", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            if (AppState.places.isEmpty()) Text("Nessuna località: cercane una qui sopra.", color = c.inkDim, fontSize = 14.sp)
            AppState.places.forEachIndexed { i, p ->
                val f = AppState.forecasts[p.id]
                val main = AppState.mainPlace()?.id == p.id
                LaunchedEffect(p.id) { AppState.refresh(p) }
                Row(
                    Modifier.fillMaxWidth().uiCard().clickable { AppState.selectedId = p.id; Nav.page = Page.METEO }.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (f != null) WeatherIcon(f.current.code, f.current.isDay, 36.dp) else Spacer(Modifier.size(36.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Text(listOfNotNull(p.region.takeIf { it.isNotBlank() }, f?.let { conditionText(it.current.code, it.current.isDay) }).joinToString(" · "), color = c.inkDim, fontSize = 12.sp)
                    }
                    Text(f?.let { fmt.temp(it.current.temp) } ?: "", color = c.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = { AppState.setMain(p) }) {
                        Icon(if (main) Icons.Outlined.Notifications else Icons.Outlined.NotificationsNone, "Principale (allerte e notifiche)", tint = if (main) c.accent else c.inkDim)
                    }
                    IconButton(onClick = { AppState.movePlace(i, i - 1) }, enabled = i > 0) { Icon(Icons.Outlined.ArrowUpward, "Su", tint = c.inkDim) }
                    IconButton(onClick = { AppState.movePlace(i, i + 1) }, enabled = i < AppState.places.size - 1) { Icon(Icons.Outlined.ArrowDownward, "Giù", tint = c.inkDim) }
                    IconButton(onClick = { AppState.removePlace(p) }) { Icon(Icons.Outlined.Delete, "Rimuovi", tint = c.inkDim) }
                }
            }
            Text("La campanella indica la località principale: allerte, notifiche e icona nell'area di notifica usano quella.", color = c.inkDim, fontSize = 12.sp)
        }
    }
}

// ------------------------------------------------------------------ Allerte

@Composable
fun AlertsPage() {
    val c = LocalAppColors.current
    val fmtT = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", java.util.Locale.ITALY)
    Column(Modifier.fillMaxSize()) {
        PageHeader("Allerte")
        ScrollPage {
            val all = AppState.places.map { it to AppState.alerts[it.id].orEmpty() }
            if (all.all { it.second.isEmpty() }) Card(Modifier.fillMaxWidth()) { Text("Nessuna allerta per le tue località.", color = c.ink, fontSize = 15.sp) }
            all.filter { it.second.isNotEmpty() }.forEach { (p, list) ->
                Text(p.name, color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                list.sortedByDescending { it.level }.forEach { a ->
                    Row(Modifier.fillMaxWidth().uiCard().padding(12.dp)) {
                        Box(Modifier.width(4.dp).height(48.dp).clip(RoundedCornerShape(2.dp)).background(alertColor(a.level)))
                        Spacer(Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("Allerta ${levelName(a.level)} · ${a.title}", color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(a.area + " · " + a.source, color = c.inkDim, fontSize = 12.sp)
                            val period = listOfNotNull(a.start?.format(fmtT), a.end?.format(fmtT)).joinToString(" → ")
                            if (period.isNotBlank()) Text(period, color = c.inkDim, fontSize = 12.sp)
                            if (a.detail.isNotBlank()) Text(a.detail, color = c.ink, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Radar

@Composable
fun RadarPage() {
    // Stessa schermata radar di Android (codice condiviso): trascina per spostare, rotellina per lo zoom.
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 8.dp))) { com.marco.mlmeteo.RadarScreen() }
}

// ------------------------------------------------------------------ Impostazioni (come Windows 11: categorie a sinistra)

enum class SetCat(val title: String) { LOOK("Aspetto"), HOME("Pagina Meteo"), SOURCE("Fonte dati"), UNITS("Unità"), NOTIF("Notifiche"), SYSTEM("Sistema"), INFO("Info") }

/** Categoria aperta nelle impostazioni. */
object SettingsNav {
    var cat by mutableStateOf(SetCat.LOOK)
}

@Composable
fun SettingsPage() {
    val c = LocalAppColors.current
    var cat by SettingsNav::cat
    Column(Modifier.fillMaxSize()) {
        PageHeader("Impostazioni")
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.width(190.dp).fillMaxHeight().padding(start = 16.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                SetCat.entries.forEach { k ->
                    val sel = k == cat
                    Text(
                        k.title, color = c.ink, fontSize = 14.sp, fontWeight = if (sel) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (sel) c.card else Color.Transparent)
                            .clickable { cat = k }.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
            }
            Box(Modifier.weight(1f)) {
                ScrollPage {
                    when (cat) {
                        SetCat.LOOK -> LookSettings()
                        SetCat.HOME -> HomeSettings()
                        SetCat.SOURCE -> SourceSettings()
                        SetCat.UNITS -> UnitSettings()
                        SetCat.NOTIF -> NotifSettings()
                        SetCat.SYSTEM -> SystemSettings()
                        SetCat.INFO -> InfoSettings()
                    }
                }
            }
        }
    }
}

@Composable
private fun SetRow(title: String, sub: String? = null, trailing: @Composable () -> Unit) {
    val c = LocalAppColors.current
    Row(Modifier.fillMaxWidth().uiCard().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.ink, fontSize = 14.sp)
            if (sub != null) Text(sub, color = c.inkDim, fontSize = 12.sp)
        }
        trailing()
    }
}

@Composable
private fun Toggle(v: Boolean, on: (Boolean) -> Unit) {
    val c = LocalAppColors.current
    Switch(v, on, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = c.accent))
}

@Composable
private fun LookSettings() {
    val c = LocalAppColors.current
    val s = AppState.settings
    SetRow("Stile dell'interfaccia", if (s.weatherColors) "Con \"Colori dal meteo\" acceso cambiano solo angoli e bordi" else UiStyles.firstOrNull { it.first == s.uiStyle }?.third) {
        Tabs(UiStyles.map { it.first to it.second }, s.uiStyle) { v -> AppState.update { it.copy(uiStyle = v) } }
    }
    SetRow("Modalità") {
        Tabs(listOf("auto" to "Come Windows", "light" to "Chiaro", "dark" to "Scuro", "amoled" to "AMOLED"), s.mode) { v -> AppState.update { it.copy(mode = v) } }
    }
    SetRow("Colore d'accento di Windows", "Altrimenti usa il colore scelto qui sotto") { Toggle(s.useWallpaper) { v -> AppState.update { it.copy(useWallpaper = v) } } }
    Row(Modifier.fillMaxWidth().uiCard().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SixColors.forEach { (argb, _) ->
            val sel = !s.useWallpaper && s.manualColor == argb
            Box(Modifier.size(36.dp).clip(CircleShape).background(Color(argb)).border(3.dp, if (sel) c.ink else Color.Transparent, CircleShape)
                .clickable { AppState.update { it.copy(useWallpaper = false, manualColor = argb) } })
        }
    }
    SetRow("Colori dal meteo", "Tutta la grafica cambia con il tempo e con la notte") { Toggle(s.weatherColors) { v -> AppState.update { it.copy(weatherColors = v) } } }
    if (!s.weatherColors) SetRow("Sfumatura in base al meteo", "Un tocco di colore, solo con \"Colori dal meteo\" spento") { Toggle(s.weatherTint) { v -> AppState.update { it.copy(weatherTint = v) } } }
    SetRow("Animazioni", "Icone e sfondo dell'intestazione") {
        Tabs(listOf("once" to "All'apertura", "always" to "Sempre", "icons" to "Solo icone", "off" to "No"), s.animations) { v -> AppState.update { it.copy(animations = v) } }
    }
    SetRow("Zoom", "Ctrl + rotellina non serve: scegli qui la grandezza di testo e schede") {
        Slider(AppState.zoom.toFloat(), { AppState.zoom = (it / 10).toInt() * 10; AppState.save() }, valueRange = 90f..150f, modifier = Modifier.width(220.dp),
            colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent))
        Text("${AppState.zoom}%", color = c.inkDim, fontSize = 13.sp)
    }
    Text("Icone meteo", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
    IconSets.chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { (id, name, desc) ->
                val sel = s.iconSet == id
                Column(
                    Modifier.weight(1f).uiCard().border(2.dp, if (sel) c.accent else Color.Transparent, RoundedCornerShape(8.dp))
                        .clickable { AppState.update { it.copy(iconSet = id) } }.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { listOf(0, 2, 63, 95).forEach { WeatherIcon(it, true, 30.dp, set = id) } }
                    Text(name, color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(desc, color = c.inkDim, fontSize = 12.sp)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** Quali pannelli mostrare nella pagina Meteo e in che ordine. */
@Composable
private fun HomeSettings() {
    val c = LocalAppColors.current
    val s = AppState.settings
    SetRow("Giorni di previsione") { Tabs(listOf("5" to "5", "7" to "7", "10" to "10", "14" to "14", "16" to "16"), s.daysCount.toString()) { v -> AppState.update { it.copy(daysCount = v.toInt()) } } }
    SetRow("Consigli abbigliamento", "Cosa mettersi, nelle fasce della giornata") { Toggle(s.clothingTips) { v -> AppState.update { it.copy(clothingTips = v) } } }
    Text("Con la finestra larga giorni, tendenza e radar stanno nella colonna a destra e le schede piccole sono raggruppate.", color = c.inkDim, fontSize = 12.sp)
    val list = s.orderedItems().filter { !it.locked && it != HomeItem.ALERTS }
    fun move(from: Int, to: Int) {
        val ids = list.map { it.id }.toMutableList()
        ids.add(to, ids.removeAt(from))
        AppState.update { st -> st.copy(homeOrder = st.orderedItems().map { it.id }.filter { it !in ids } + ids) }
    }
    list.forEachIndexed { i, item ->
        Row(Modifier.fillMaxWidth().uiCard().padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(item.title, color = c.ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = { move(i, i - 1) }, enabled = i > 0) { Icon(Icons.Outlined.ArrowUpward, "Su", tint = c.inkDim) }
            IconButton(onClick = { move(i, i + 1) }, enabled = i < list.lastIndex) { Icon(Icons.Outlined.ArrowDownward, "Giù", tint = c.inkDim) }
            Toggle(item.id !in s.hidden) { v -> AppState.update { it.copy(hidden = if (v) it.hidden - item.id else it.hidden + item.id) } }
        }
    }
    Text("Ripristina predefiniti", color = c.accent, fontSize = 14.sp, modifier = Modifier.clickable {
        AppState.update { it.copy(homeOrder = DefaultHomeOrder, hidden = emptySet(), daysCount = 10) }
    })
}

@Composable
private fun SourceSettings() {
    val c = LocalAppColors.current
    val s = AppState.settings
    val fmt = Fmt(s)
    val place = AppState.selected()
    // temperatura attuale secondo ogni fonte, per confrontarle
    var compare by remember { mutableStateOf<Map<String, Pair<Double, Int>?>?>(null) }
    LaunchedEffect(place?.id) { compare = null; if (place != null) compare = try { WeatherRepo.compareAll(place) } catch (e: java.io.IOException) { emptyMap() } }

    @Composable
    fun row(src: Source, sub: String, enabled: Boolean = true, trailing: @Composable () -> Unit = {}) = Row(
        Modifier.fillMaxWidth().uiCard().clickable(enabled = enabled) { AppState.update { it.copy(sourceId = src.id) } }.padding(start = 8.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(s.sourceId == src.id, { AppState.update { it.copy(sourceId = src.id) } }, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(src.name, color = c.ink, fontSize = 14.sp)
            Text(sub, color = c.inkDim, fontSize = 12.sp)
        }
        trailing()
    }
    Text("La fonte scelta vale per tutte le località." + (place?.let { " Temperature attuali a ${it.name}." } ?: ""), color = c.inkDim, fontSize = 12.sp)
    val average = compare?.filterKeys { it in Sources.consensusMembers }?.values?.filterNotNull()?.map { it.first }?.filter { it.ok() }?.takeIf { it.isNotEmpty() }?.average()
    row(Sources.consensus, "Media pesata di ECMWF, AIFS, ICON, ItaliaMeteo, Météo-France e Met Office") {
        if (average != null) Text(fmt.temp(average), color = c.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
    Sources.free.filter { f -> AppState.places.isEmpty() || AppState.places.any { Sources.covers(f.id, it.lat, it.lon) } }.forEach { src ->
        val v = compare?.get(src.id)
        row(src, src.area + (if (v != null) " · ${conditionText(v.second)}" else if (!compare.isNullOrEmpty()) " · non disponibile qui" else "")) {
            if (v != null) {
                WeatherIcon(v.second, true, 26.dp)
                Spacer(Modifier.width(8.dp))
                Text(fmt.temp(v.first), color = c.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    Text("Con la tua chiave API", color = c.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
    Text("Le chiavi restano su questo PC, cifrate con il tuo utente di Windows. Salva la chiave e poi scegli la fonte.", color = c.inkDim, fontSize = 12.sp)
    Sources.keyed.forEach { src ->
        val saved = s.apiKeys[src.id].orEmpty()
        var text by remember(src.id, saved) { mutableStateOf(saved) }
        row(src, if (saved.isNotEmpty()) "Chiave salvata" else "Inserisci la chiave per usarla", enabled = saved.isNotEmpty()) {
            OutlinedTextField(text, { text = it.trim() }, Modifier.width(260.dp), singleLine = true, label = { Text("Chiave API") }, visualTransformation = PasswordVisualTransformation())
            Spacer(Modifier.width(12.dp))
            Text("Salva", color = if (text != saved) c.accent else c.inkDim, fontSize = 14.sp, modifier = Modifier.clickable(enabled = text != saved) {
                AppState.update { it.copy(apiKeys = if (text.isEmpty()) it.apiKeys - src.id else it.apiKeys + (src.id to text)) }
            })
        }
    }
}

@Composable
private fun UnitSettings() {
    val s = AppState.settings
    SetRow("Temperatura") { Tabs(listOf("C" to "°C", "F" to "°F"), s.tempUnit) { v -> AppState.update { it.copy(tempUnit = v) } } }
    SetRow("Vento") { Tabs(listOf("kmh" to "km/h", "ms" to "m/s", "kn" to "nodi", "bft" to "Beaufort", "mph" to "mph"), s.windUnit) { v -> AppState.update { it.copy(windUnit = v) } } }
    SetRow("Pioggia: cosa mostrare", "Se la fonte non dà la probabilità si vedono i millimetri") {
        Tabs(listOf("prob" to "Probabilità", "mm" to "Quantità", "both" to "Entrambe"), s.rainDisplay) { v -> AppState.update { it.copy(rainDisplay = v) } }
    }
    SetRow("Quantità di pioggia") { Tabs(listOf("mm" to "mm", "in" to "pollici"), s.rainUnit) { v -> AppState.update { it.copy(rainUnit = v) } } }
    SetRow("Pressione") { Tabs(listOf("hpa" to "hPa", "mmhg" to "mmHg", "inhg" to "inHg"), s.pressureUnit) { v -> AppState.update { it.copy(pressureUnit = v) } } }
    SetRow("Visibilità") { Tabs(listOf("km" to "chilometri", "mi" to "miglia"), s.visUnit) { v -> AppState.update { it.copy(visUnit = v) } } }
    SetRow("Orologio a 24 ore") { Toggle(s.clock24) { v -> AppState.update { it.copy(clock24 = v) } } }
}

@Composable
private fun NotifSettings() {
    val s = AppState.settings
    SetRow("Allerte meteo", "Notifica di Windows per la località principale") { Toggle(s.notifAlerts) { v -> AppState.update { it.copy(notifAlerts = v) } } }
    SetRow("Livello minimo") {
        Tabs(listOf("1" to "Gialla", "2" to "Arancione", "3" to "Rossa"), s.alertMinLevel.toString()) { v -> AppState.update { it.copy(alertMinLevel = v.toInt()) } }
    }
    SetRow("Vento forte", "Calcolata dalla previsione: raffiche da 60 km/h (grave da 75)") {
        Toggle(s.alertWind) { v -> AppState.update { it.copy(alertWind = v) }; AppState.refreshAlerts() }
    }
    SetRow("Pioggia forte", "Calcolata dalla previsione: da 10 mm/h o 30 mm (grave da 20 mm/h o 50 mm)") {
        Toggle(s.alertRain) { v -> AppState.update { it.copy(alertRain = v) }; AppState.refreshAlerts() }
    }
    SetRow("Pioggia in arrivo", "\"Pioggia tra circa 15 minuti\"") { Toggle(s.notifRain) { v -> AppState.update { it.copy(notifRain = v) } } }
    DigestSlots.forEach { (slot, title) ->
        val on = digestOn(s, slot)
        val at = digestMinutes(s, slot)
        SetRow(title, if (on) "Alle ${clockText(at)}" else "Spenta") {
            if (on) {
                fun shift(by: Int) = AppState.update { it.withDigest(slot, minutes = Math.floorMod(at + by, 24 * 60)) }
                IconButton(onClick = { shift(-15) }) { Icon(Icons.Outlined.Remove, "15 minuti prima", tint = LocalAppColors.current.inkDim) }
                Text(clockText(at), color = LocalAppColors.current.ink, fontSize = 14.sp)
                IconButton(onClick = { shift(15) }) { Icon(Icons.Outlined.Add, "15 minuti dopo", tint = LocalAppColors.current.inkDim) }
            }
            Toggle(on) { v -> AppState.update { it.withDigest(slot, on = v) } }
        }
    }
    Text("Avvisi personali", color = LocalAppColors.current.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
    val main = AppState.mainPlace()
    PersonalRule.entries.forEach { r ->
        val st = s.rule(r)
        val next = main?.let { p -> AppState.forecasts[p.id]?.let { personalNotice(r, it, AppState.air[p.id], s) } }
        SetRow(r.title, if (st.on) next?.title ?: "Adesso non scatterebbe" else r.info) {
            if (st.on) {
                IconButton(onClick = { AppState.update { it.withRule(r, threshold = st.threshold - r.step) } }) { Icon(Icons.Outlined.Remove, "Abbassa la soglia", tint = LocalAppColors.current.inkDim) }
                Text(r.thresholdText(st.threshold, Fmt(s)), color = LocalAppColors.current.ink, fontSize = 14.sp)
                IconButton(onClick = { AppState.update { it.withRule(r, threshold = st.threshold + r.step) } }) { Icon(Icons.Outlined.Add, "Alza la soglia", tint = LocalAppColors.current.inkDim) }
            }
            Toggle(st.on) { v -> AppState.update { it.withRule(r, on = v) } }
        }
    }
    SetRow("Silenzio notturno", "Dalle 22 alle 7 niente pioggia, avvisi personali e allerte gialle o arancioni") { Toggle(s.quietNight) { v -> AppState.update { it.copy(quietNight = v) } } }
    Text("Le notifiche arrivano finché MLMeteo è aperta, anche solo nell'area di notifica.", color = LocalAppColors.current.inkDim, fontSize = 12.sp)
}

@Composable
private fun SystemSettings() {
    val s = AppState.settings
    SetRow("Chiudi nell'area di notifica", "La X nasconde la finestra: MLMeteo resta vicino all'orologio") {
        Toggle(AppState.closeToTray) { AppState.closeToTray = it; AppState.save() }
    }
    SetRow("Avvia con Windows", "Parte nascosta nell'area di notifica") {
        Toggle(AppState.autostart) { AppState.autostart = it; WinSys.setAutostart(it); AppState.save() }
    }
    SetRow("Aggiornamento automatico") {
        Tabs(listOf("30" to "30 min", "60" to "1 ora", "120" to "2 ore", "180" to "3 ore"), s.updateFreq.toString()) { v -> AppState.update { it.copy(updateFreq = v.toInt()) } }
    }
}

@Composable
private fun InfoSettings() {
    val c = LocalAppColors.current
    val version = System.getProperty("jpackage.app-version") ?: "sviluppo"
    var latest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    SetRow("MLMeteo per Windows", "Versione $version · parte delle MLapps") {}
    SetRow("Aggiornamenti", latest?.let { (tag, _) -> if (tag.removePrefix("v") == version) "Hai l'ultima versione" else "Disponibile la $tag" } ?: "Controlla se c'è una versione nuova") {
        val l = latest
        if (l != null && l.first.removePrefix("v") != version) {
            Text("Scarica", color = c.accent, fontSize = 14.sp, modifier = Modifier.clickable { WinSys.open(l.second) })
        } else {
            Text(if (checking) "Controllo…" else "Controlla", color = c.accent, fontSize = 14.sp, modifier = Modifier.clickable {
                checking = true
                scope.launch {
                    latest = try {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val o = JSONObject(com.marco.mlmeteo.Net.get("https://api.github.com/repos/marco90-cyber/MLmeteo/releases/latest"))
                            val assets = o.getJSONArray("assets")
                            val msi = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".msi") }
                            o.getString("tag_name") to (msi?.getString("browser_download_url") ?: o.getString("html_url"))
                        }
                    } catch (e: Exception) { null }
                    checking = false
                }
            })
        }
    }
    var showLog by remember { mutableStateOf(false) }
    var verbose by remember { mutableStateOf(Log.verbose) }
    SetRow("Registro (log)", "Memoria: ${Log.memory()} · ${Log.file?.absolutePath}") {
        Text(if (showLog) "Nascondi" else "Mostra", color = c.accent, fontSize = 14.sp, modifier = Modifier.clickable { showLog = !showLog })
        Spacer(Modifier.width(16.dp))
        Text("Apri cartella", color = c.accent, fontSize = 14.sp, modifier = Modifier.clickable {
            try { java.awt.Desktop.getDesktop().open(Log.dir) } catch (e: Exception) { }
        })
        Spacer(Modifier.width(16.dp))
        Text("Copia", color = c.accent, fontSize = 14.sp, modifier = Modifier.clickable {
            copyText(Log.tail(500))
        })
    }
    SetRow("Log dettagliato", "Registra anche ricerche e aggiornamenti (utile per segnalare un problema)") {
        Toggle(verbose) { verbose = it; Log.verbose = it; Log.i("Log dettagliato: $it") }
    }
    if (showLog) {
        Text(
            Log.tail(200).ifBlank { "Il registro è vuoto." }, color = c.ink, fontSize = 11.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth().uiCard().padding(12.dp),
        )
    }
    SetRow("Codice sorgente", "github.com/marco90-cyber/MLmeteo") {
        Text("Apri", color = c.accent, fontSize = 14.sp, modifier = Modifier.clickable { WinSys.open("https://github.com/marco90-cyber/MLmeteo") })
    }
    Text("Dati: Open-Meteo, MET Norway, Copernicus CAMS, Protezione Civile, MeteoAlarm. Icone disegnate da MLMeteo.", color = c.inkDim, fontSize = 12.sp)
}
