package com.marco.mlmeteo

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Masks
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Link della community e delle donazioni (vuoti = voce nascosta). */
const val DONATE_URL = ""
const val TELEGRAM_URL = ""

@Composable
fun SettingsScreen() {
    val s = AppState.settings
    Page("Impostazioni") {
        SectionTitle("Fonti dati")
        Group {
            SettingRow("Dati meteo", Sources.byId(s.sourceId).name, Icons.Filled.CloudQueue, onClick = { Nav.go(Screen.SOURCES) }, trailing = { com.marco.mltheme.MLChevron() })
            Divider()
            RadarSourceRow()
            Divider()
            SettingRow("Qualità dell'aria", "Copernicus CAMS", Icons.Filled.Air)
            Divider()
            ChoiceRow(
                "Ore della mappa dettagliata", Icons.Filled.AccessTime,
                listOf(
                    Choice("6", "Prossime 6 ore", "Circa 8 MB per strato."),
                    Choice("12", "Prossime 12 ore", "Circa 15 MB per strato."),
                    Choice("24", "Prossime 24 ore", "ICON-2I arriva al massimo a 24 ore."),
                    Choice("48", "Prossime 48 ore", "ICON-2I resta a 24 ore."),
                    Choice("72", "Prossimi 3 giorni", "ICON-2I resta a 24 ore, ICON-D2 a 48."),
                ),
                s.icon2iHours.toString(),
            ) { v -> AppState.update { it.copy(icon2iHours = v.toInt()) } }
            Divider()
            SettingRow("Chiavi API", "OpenWeatherMap, WeatherAPI, AccuWeather…", Icons.Filled.Key, onClick = { Nav.go(Screen.API_KEYS) }, trailing = { com.marco.mltheme.MLChevron() })
        }

        SectionTitle("Località")
        Group {
            SettingRow("Gestisci località", "${AppState.savedPlaces.size} salvate", Icons.Filled.Place, onClick = { Nav.go(Screen.PLACES) }, trailing = { com.marco.mltheme.MLChevron() })
            Divider()
            SwitchRow("Usa posizione GPS", "Mostra il meteo dove ti trovi", Icons.Filled.MyLocation, checked = s.useGps) { v ->
                AppState.update { it.copy(useGps = v) }
                if (v) AppState.locate()
            }
            if (s.useGps) {
                Divider()
                BackgroundLocationRow()
            }
        }

        SectionTitle("Aspetto")
        Group {
            SettingRow("Tema e colori", if (s.useWallpaper) "Colori dallo sfondo" else "Colore manuale", Icons.Filled.Palette,
                onClick = { Nav.go(Screen.APPEARANCE) }, trailing = { com.marco.mltheme.MLChevron() })
            Divider()
            SettingRow("Set di icone", iconSetName(s.iconSet), Icons.Filled.Brush, onClick = { Nav.go(Screen.APPEARANCE) }, trailing = { com.marco.mltheme.MLChevron() })
            Divider()
            SettingRow("Elementi della Home", "Scegli cosa vedere e in che ordine", Icons.Filled.Dashboard, onClick = { Nav.go(Screen.HOME_ITEMS) }, trailing = { com.marco.mltheme.MLChevron() })
        }

        SectionTitle("Unità")
        Group {
            SettingRow("Unità di misura", "Temperatura, vento, pioggia, pressione…", Icons.Filled.Straighten, onClick = { Nav.go(Screen.UNITS) }, trailing = { com.marco.mltheme.MLChevron() })
        }

        SectionTitle("Notifiche e widget")
        Group {
            SettingRow("Notifiche", "Allerte, avvisi personali, pioggia, previsioni del giorno", Icons.Filled.Notifications,
                onClick = { Nav.go(Screen.NOTIFICATIONS) }, trailing = { com.marco.mltheme.MLChevron() })
            Divider()
            SettingRow("Widget", "I tuoi widget: modifica località, contenuto e aspetto", Icons.Filled.Widgets, onClick = { Nav.go(Screen.WIDGETS) }, trailing = { com.marco.mltheme.MLChevron() })
            Divider()
            ChoiceRow(
                "Aggiornamento in background", Icons.Filled.Refresh,
                listOf(Choice("30", "Ogni 30 minuti"), Choice("60", "Ogni ora"), Choice("120", "Ogni 2 ore"), Choice("180", "Ogni 3 ore")),
                s.updateFreq.toString(),
            ) { v -> AppState.update { it.copy(updateFreq = v.toInt()) } }
            Divider()
            SwitchRow("Solo con Wi-Fi", "Aggiorna in background solo quando sei in Wi-Fi", checked = s.wifiOnly) { v ->
                AppState.update { it.copy(wifiOnly = v) }
            }
        }

        SectionTitle("Info")
        Group {
            SettingRow("Informazioni", "Versione, aggiornamenti, crediti", Icons.Filled.Info, onClick = { Nav.go(Screen.INFO) }, trailing = { com.marco.mltheme.MLChevron() })
        }
    }
}

// ------------------------------------------------------------------ aspetto

@Composable
fun AppearanceScreen() {
    val c = LocalAppColors.current
    val s = AppState.settings
    Page("Aspetto") {
        SectionTitle("Stile")
        Group {
            ChoiceRow(
                "Stile dell'interfaccia", null,
                UiStyles.map { (id, name, desc) -> Choice(id, name, desc) },
                s.uiStyle,
            ) { v -> AppState.update { it.copy(uiStyle = v) } }
        }
        Hint("Fluent e Vetro scuro sono gli stili della versione per Windows: puoi usarli anche qui.")

        SectionTitle("Tema")
        Group {
            val canWall = Build.VERSION.SDK_INT >= 31
            SwitchRow(
                "Colori dallo sfondo",
                if (canWall) "Material You: la palette segue il wallpaper" else "Richiede Android 12 o successivo",
                checked = s.useWallpaper && canWall, enabled = canWall,
            ) { v -> AppState.update { it.copy(useWallpaper = v) } }
            Divider()
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Colore manuale", color = c.ink, fontSize = TextSize.m)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SixColors.forEach { (argb, name) ->
                        val sel = !s.useWallpaper && s.manualColor == argb
                        Box(
                            Modifier.size(44.dp).clip(CircleShape).background(Color(argb))
                                .border(3.dp, if (sel) c.ink else Color.Transparent, CircleShape)
                                .clickable { AppState.update { it.copy(useWallpaper = false, manualColor = argb) } },
                            contentAlignment = Alignment.Center,
                        ) { if (sel) Icon(Icons.Filled.Check, contentDescription = name, tint = Color(0xFF16151C)) }
                    }
                }
            }
            Divider()
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Modalità", color = c.ink, fontSize = TextSize.m)
                Segmented(
                    listOf("light" to "Chiaro", "dark" to "Scuro", "auto" to "Auto", "amoled" to "AMOLED"),
                    s.mode,
                ) { m -> AppState.update { it.copy(mode = m) } }
            }
            Divider()
            val ml = com.marco.mltheme.MLThemeSettings.get(androidx.compose.ui.platform.LocalContext.current)
            com.marco.mltheme.MLChoiceRow(
                "Stile degli interruttori",
                com.marco.mltheme.SWITCH_STYLES,
                ml.switchStyle,
                preview = { com.marco.mltheme.SwitchStylePreview(it) },
            ) { ml.switchStyle = it }
            Divider()
            SwitchRow("Colori dal meteo", "Tutta la grafica cambia con il tempo e con la notte", checked = s.weatherColors) { v ->
                AppState.update { it.copy(weatherColors = v) }
            }
            Divider()
            SwitchRow("Consigli abbigliamento", "Cosa mettersi, nelle fasce della giornata", checked = s.clothingTips) { v ->
                AppState.update { it.copy(clothingTips = v) }
            }
            Divider()
            SwitchRow("Sfumatura in base al meteo", "Solo con \"Colori dal meteo\" spento", checked = s.weatherTint, enabled = !s.weatherColors) { v ->
                AppState.update { it.copy(weatherTint = v) }
            }
        }

        SectionTitle("Animazioni")
        Group {
            ChoiceRow(
                "Card principale", null,
                listOf(
                    Choice("once", "Solo all'apertura", "Fermo → si anima → torna fermo. Tocca la card per rivederla."),
                    Choice("always", "Sempre", "Icona e sfondo sempre in movimento"),
                    Choice("icons", "Solo icone", "L'icona si anima, lo sfondo resta fermo"),
                    Choice("off", "No", "Tutto fermo"),
                ),
                s.animations,
            ) { v -> AppState.update { it.copy(animations = v) } }
        }
        Hint("Nuvole che passano, pioggia, neve, lampi e stelle nella card principale. Le animazioni si fermano quando l'app non è aperta.")

        SectionTitle("Icone meteo")
        val rows = IconSets.chunked(2)
        rows.forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (id, name, desc) ->
                    val sel = s.iconSet == id
                    Column(
                        Modifier.weight(1f).clip(Round.m).background(c.card)
                            .border(2.dp, if (sel) c.accent else Color.Transparent, Round.m)
                            .clickable { AppState.update { it.copy(iconSet = id) } }.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(0 to true, 2 to true, 63 to true, 95 to true).forEach { (code, day) ->
                                WeatherIcon(code, day, 32.dp, set = id)
                            }
                        }
                        Text(name, color = c.ink, fontSize = TextSize.m, fontWeight = FontWeight.Medium)
                        Text(desc, color = c.inkDim, fontSize = TextSize.xs)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Hint("Tutte le icone sono disegnate da MLMeteo, nessuna licenza esterna.")
    }
}

// ------------------------------------------------------------------ elementi della Home

@Composable
fun HomeItemsScreen() {
    val c = LocalAppColors.current
    val s = AppState.settings
    val items = s.orderedItems()
    Page("Elementi della Home") {
        // anteprima in piccolo
        CardBox(padding = 12) {
            Text("Anteprima", color = c.inkDim, fontSize = TextSize.xs)
            Spacer(Modifier.height(6.dp))
            val vis = items.filter { s.visible(it) }
            var i = 0
            while (i < vis.size) {
                val it = vis[i]
                if (it.small) {
                    val next = vis.getOrNull(i + 1)?.takeIf { n -> n.small }
                    Row(Modifier.padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        MiniBlock(it, Modifier.weight(1f))
                        if (next != null) MiniBlock(next, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
                    }
                    i += if (next != null) 2 else 1
                } else {
                    MiniBlock(it, Modifier.fillMaxWidth().padding(vertical = 2.dp))
                    i++
                }
            }
        }

        val rowHeight = with(LocalDensity.current) { 64.dp.toPx() }
        var dragIndex by remember { mutableStateOf(-1) }
        var dragOffset by remember { mutableFloatStateOf(0f) }
        Group {
            items.forEachIndexed { i, item ->
                if (i > 0) Divider()
                val currentIndex by rememberUpdatedState(i)
                val handle = Modifier.pointerInput(item.id) {
                    detectDragGestures(
                        onDragStart = { dragIndex = currentIndex; dragOffset = 0f },
                        onDragEnd = { dragIndex = -1; dragOffset = 0f },
                        onDragCancel = { dragIndex = -1; dragOffset = 0f },
                    ) { change, amount ->
                        change.consume()
                        dragOffset += amount.y
                        val idx = dragIndex
                        val list = AppState.settings.orderedItems().map { x -> x.id }.toMutableList()
                        val to = when {
                            dragOffset > rowHeight * 0.6f && idx < list.lastIndex -> idx + 1
                            dragOffset < -rowHeight * 0.6f && idx > 0 -> idx - 1
                            else -> idx
                        }
                        if (to != idx && idx >= 0) {
                            list.add(to, list.removeAt(idx))
                            AppState.update { st -> st.copy(homeOrder = list) }
                            dragOffset += if (to > idx) -rowHeight else rowHeight
                            dragIndex = to
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp)
                        .graphicsLayer { translationY = if (dragIndex == i) dragOffset else 0f }
                        .background(if (dragIndex == i) c.card2 else Color.Transparent)
                        .padding(start = 8.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.DragHandle, contentDescription = "Trascina", tint = c.inkDim,
                        modifier = handle.padding(12.dp).size(24.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, color = c.ink, fontSize = TextSize.m)
                        if (item.locked) Text("Sempre visibile", color = c.inkDim, fontSize = TextSize.xs)
                    }
                    if (item.locked) {
                        Icon(Icons.Filled.Lock, contentDescription = "Sempre visibile", tint = c.inkDim, modifier = Modifier.padding(end = 12.dp))
                    } else {
                        com.marco.mltheme.MLSwitch(checked = item.id !in s.hidden, onCheckedChange = { v ->
                            AppState.update { st -> st.copy(hidden = if (v) st.hidden - item.id else st.hidden + item.id) }
                        })
                    }
                }
                if (item == HomeItem.HOURS && item.id !in s.hidden) {
                    Column(Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp)) {
                        Text("Quanti giorni", color = c.inkDim, fontSize = TextSize.s)
                        Spacer(Modifier.height(6.dp))
                        Segmented(listOf("5" to "5", "7" to "7", "10" to "10", "16" to "16"), s.daysCount.toString()) { v ->
                            AppState.update { it.copy(daysCount = v.toInt()) }
                        }
                    }
                }
            }
        }
        TextButton(onClick = {
            AppState.update { it.copy(homeOrder = DefaultHomeOrder, hidden = emptySet(), daysCount = 10) }
        }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Ripristina predefiniti") }
    }
}

@Composable
private fun MiniBlock(item: HomeItem, modifier: Modifier) {
    val c = LocalAppColors.current
    val h = when (item) {
        HomeItem.MAIN -> 46; HomeItem.DAYPARTS -> 40; HomeItem.TIMELINE -> 32; HomeItem.SOURCE -> 12; HomeItem.HOURS -> 64
        HomeItem.RADAR -> 36; else -> 24
    }
    Box(
        modifier.height(h.dp).clip(Round.xs)
            .background(if (item == HomeItem.MAIN) c.accentContainer else c.card2),
        contentAlignment = Alignment.Center,
    ) {
        Text(item.title, color = if (item == HomeItem.MAIN) c.onAccentContainer else c.inkDim, fontSize = TextSize.xs, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------ unità

@Composable
fun UnitsScreen() {
    val s = AppState.settings
    Page("Unità") {
        Group {
            ChoiceRow("Temperatura", Icons.Filled.Thermostat, listOf(Choice("C", "Celsius (°C)"), Choice("F", "Fahrenheit (°F)")), s.tempUnit) { v ->
                AppState.update { it.copy(tempUnit = v) }
            }
            Divider()
            ChoiceRow(
                "Vento", Icons.Filled.Air,
                listOf(Choice("kmh", "km/h"), Choice("ms", "m/s"), Choice("kn", "Nodi"), Choice("bft", "Beaufort"), Choice("mph", "mph")),
                s.windUnit,
            ) { v -> AppState.update { it.copy(windUnit = v) } }
            Divider()
            ChoiceRow(
                "Pioggia: cosa mostrare", Icons.Filled.WaterDrop,
                listOf(
                    Choice("prob", "Probabilità (%)", "Se la fonte non dà la probabilità vengono mostrati i millimetri."),
                    Choice("mm", "Quantità (mm)"),
                    Choice("both", "Entrambe (% · mm)"),
                ),
                s.rainDisplay,
            ) { v -> AppState.update { it.copy(rainDisplay = v) } }
            Divider()
            ChoiceRow("Quantità di pioggia", Icons.Filled.WaterDrop, listOf(Choice("mm", "Millimetri (mm)"), Choice("in", "Pollici (in)")), s.rainUnit) { v ->
                AppState.update { it.copy(rainUnit = v) }
            }
            Divider()
            ChoiceRow("Pressione", Icons.Filled.Speed, listOf(Choice("hpa", "hPa"), Choice("mmhg", "mmHg"), Choice("inhg", "inHg")), s.pressureUnit) { v ->
                AppState.update { it.copy(pressureUnit = v) }
            }
            Divider()
            ChoiceRow("Visibilità", Icons.Filled.Visibility, listOf(Choice("km", "Chilometri"), Choice("mi", "Miglia")), s.visUnit) { v ->
                AppState.update { it.copy(visUnit = v) }
            }
            Divider()
            ChoiceRow("Formato ora", Icons.Filled.AccessTime, listOf(Choice("24", "24 ore"), Choice("12", "12 ore")), if (s.clock24) "24" else "12") { v ->
                AppState.update { it.copy(clock24 = v == "24") }
            }
        }
    }
}

// ------------------------------------------------------------------ notifiche

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen() {
    val s = AppState.settings
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(Notify.canPost(ctx)) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted = it }
    fun need() { if (!granted && Build.VERSION.SDK_INT >= 33) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    var picking by remember { mutableStateOf<String?>(null) }
    val main = AppState.mainPlace()
    Page("Notifiche") {
        if (!granted) {
            CardBox {
                Text("Le notifiche sono disattivate per MLMeteo.", color = LocalAppColors.current.ink, fontSize = TextSize.m)
                Spacer(Modifier.height(8.dp))
                Button(onClick = { need() }) { Text("Consenti notifiche") }
            }
        }
        Hint("Allerte e pioggia riguardano la località con la campanella" + (main?.let { ": ${it.name}." } ?: "."))
        Group {
            SwitchRow("Allerte meteo", "Protezione Civile, MeteoAlarm e previsione", Icons.Filled.Notifications, checked = s.notifAlerts) { v ->
                AppState.update { it.copy(notifAlerts = v) }; if (v) need()
            }
            if (s.notifAlerts) {
                Divider()
                ChoiceRow(
                    "Livello minimo", null,
                    listOf(Choice("1", "Da gialla"), Choice("2", "Da arancione"), Choice("3", "Solo rossa")),
                    s.alertMinLevel.toString(),
                ) { v -> AppState.update { it.copy(alertMinLevel = v.toInt()) } }
                Divider()
                SwitchRow("Vento forte", "Calcolata dalla previsione: raffiche da 60 km/h (grave da 75)", Icons.Filled.Air, checked = s.alertWind) { v ->
                    AppState.update { it.copy(alertWind = v) }; AppState.refreshAlerts()
                }
                Divider()
                SwitchRow("Pioggia forte", "Calcolata dalla previsione: da 10 mm/h o 30 mm (grave da 20 mm/h o 50 mm)", Icons.Filled.Thunderstorm, checked = s.alertRain) { v ->
                    AppState.update { it.copy(alertRain = v) }; AppState.refreshAlerts()
                }
            }
            Divider()
            SwitchRow("Pioggia in arrivo", "\"Pioggia tra circa 15 minuti\"", Icons.Filled.WaterDrop, checked = s.notifRain) { v ->
                AppState.update { it.copy(notifRain = v) }; if (v) need()
            }
            Divider()
            DigestSlots.forEachIndexed { i, (slot, title) ->
                if (i > 0) Divider()
                val on = digestOn(s, slot)
                val m = digestMinutes(s, slot)
                SwitchRow(title, "Alle ${clockText(m)}", Icons.Filled.AccessTime, checked = on) { v ->
                    AppState.update { it.withDigest(slot, on = v) }
                    if (v) need()
                }
                if (on) {
                    Divider()
                    SettingRow("Orario", "Alle ${clockText(m)}", null, onClick = { picking = slot })
                }
            }
            Divider()
            SwitchRow("Temperatura nella barra di stato", "Notifica fissa con la temperatura come icona", Icons.Filled.Thermostat, checked = s.notifStatus) { v ->
                AppState.update { it.copy(notifStatus = v) }; if (v) need()
            }
            Divider()
            SwitchRow("Silenzio notturno", "Dalle 22 alle 7 niente pioggia, avvisi personali e allerte gialle o arancioni", checked = s.quietNight) { v ->
                AppState.update { it.copy(quietNight = v) }
            }
        }
        SectionTitle("Avvisi personali")
        Hint("Scegli tu la soglia. Ogni avviso guarda le prossime 24 ore e arriva al massimo una volta al giorno.")
        Group {
            val fmt = Fmt(s)
            PersonalRule.entries.forEachIndexed { i, r ->
                if (i > 0) Divider()
                val st = s.rule(r)
                SwitchRow(r.title, r.info, personalIcon(r), checked = st.on) { v ->
                    AppState.update { it.withRule(r, on = v) }; if (v) need()
                }
                if (st.on) {
                    Divider()
                    val next = main?.let { p -> AppState.forecasts[p.id]?.let { personalNotice(r, it, AppState.air[p.id], s) } }
                    SettingRow("Soglia: ${r.thresholdText(st.threshold, fmt)}", next?.title ?: "Adesso non scatterebbe") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            StepButton(Icons.Filled.Remove, "Abbassa la soglia", st.threshold > r.range.first) { AppState.update { it.withRule(r, threshold = st.threshold - r.step) } }
                            StepButton(Icons.Filled.Add, "Alza la soglia", st.threshold < r.range.last) { AppState.update { it.withRule(r, threshold = st.threshold + r.step) } }
                        }
                    }
                }
            }
        }
        Hint("Le notifiche usano l'aggiornamento in background (Impostazioni → Notifiche e widget). Le previsioni del giorno possono arrivare con qualche minuto di ritardo se il telefono è in risparmio energetico.")
    }
    picking?.let { slot ->
        val m0 = digestMinutes(s, slot)
        val st = androidx.compose.material3.rememberTimePickerState(m0 / 60, m0 % 60, is24Hour = true)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { picking = null },
            title = { Text("Orario della previsione") },
            text = { androidx.compose.material3.TimePicker(state = st) },
            confirmButton = {
                TextButton(onClick = {
                    AppState.update { it.withDigest(slot, minutes = st.hour * 60 + st.minute) }
                    picking = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = null }) { Text("Annulla") } },
        )
    }
}

private fun personalIcon(r: PersonalRule) = when (r) {
    PersonalRule.FROST -> Icons.Filled.AcUnit
    PersonalRule.HEAT -> Icons.Filled.Thermostat
    PersonalRule.GUST -> Icons.Filled.Air
    PersonalRule.UV -> Icons.Filled.WbSunny
    PersonalRule.AIR -> Icons.Filled.Masks
}

@Composable
private fun StepButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(c.card2).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = label, tint = if (enabled) c.ink else c.inkDim.copy(alpha = 0.4f)) }
}

// ------------------------------------------------------------------ chiavi API

@Composable
fun ApiKeysScreen() {
    val s = AppState.settings
    Page("Chiavi API") {
        Hint("Le chiavi restano solo sul tuo telefono. Dopo aver salvato la chiave, scegli la fonte in Fonte dati. Le chiavi appena create possono impiegare un po' ad attivarsi.")
        Sources.keyed.forEach { src ->
            var text by remember(src.id) { mutableStateOf(s.apiKeys[src.id] ?: "") }
            CardBox {
                Text(src.name, color = LocalAppColors.current.ink, fontSize = TextSize.m, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text, onValueChange = { text = it.trim() }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), label = { Text("Chiave API") },
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = {
                    AppState.update { st -> st.copy(apiKeys = st.apiKeys + (src.id to text)) }
                }, enabled = text != (s.apiKeys[src.id] ?: "")) { Text("Salva") }
            }
        }
    }
}

// ------------------------------------------------------------------ info

@Composable
fun InfoScreen() {
    val ctx = LocalContext.current
    fun open(url: String) = try {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) { }
    Page("Informazioni") {
        Group {
            SettingRow("MLMeteo", "Versione ${AppUpdate.installedName(ctx)} · parte delle MLapps", Icons.Filled.Info)
            Divider()
            SettingRow("Controlla aggiornamenti", "Dalle release su GitHub", Icons.Filled.SystemUpdate, onClick = { AppUpdate.open(ctx) })
            if (DONATE_URL.isNotBlank()) {
                Divider()
                SettingRow("Dona", "Sostieni lo sviluppo con PayPal", Icons.Filled.Favorite, onClick = { open(DONATE_URL) })
            }
            if (TELEGRAM_URL.isNotBlank()) {
                Divider()
                SettingRow("Community MLapps", "Gruppo Telegram", Icons.Filled.Groups, onClick = { open(TELEGRAM_URL) })
            }
            Divider()
            SettingRow("Codice sorgente", "github.com/marco90-cyber/MLmeteo", Icons.Filled.Policy, onClick = { open("https://github.com/marco90-cyber/MLmeteo") })
        }
        SectionTitle("Registro (log)")
        LogGroup()
        SectionTitle("Crediti dati")
        CardBox {
            Text(
                "Previsioni: Open-Meteo.com (CC BY 4.0) con i modelli di ECMWF, DWD, Météo-France, ItaliaMeteo ARPAE, UK Met Office, " +
                    "NOAA, MeteoSwiss, KNMI, DMI, JMA, CMA, Environment Canada.\n" +
                    "YR.no: MET Norway (api.met.no, CC BY 4.0).\n" +
                    "Qualità dell'aria: Copernicus Atmosphere Monitoring Service (via Open-Meteo).\n" +
                    "Radar: Dipartimento della Protezione Civile. Fulmini: EUMETSAT.\n" +
                    "Mappe di previsione: ItaliaMeteo, Deutscher Wetterdienst, ECMWF (CC BY 4.0), NOAA.\n" +
                    "Allerte: Protezione Civile, MeteoAlarm.\n" +
                    "Mappe: © OpenStreetMap contributors (openstreetmap.org/copyright).\n" +
                    "Ricerca località: Open-Meteo Geocoding (GeoNames), OpenStreetMap Nominatim.",
                color = LocalAppColors.current.inkDim, fontSize = TextSize.s,
            )
        }
        SectionTitle("Privacy")
        CardBox {
            Text(
                "MLMeteo non raccoglie dati. La posizione viene usata solo sul telefono e inviata, arrotondata, ai servizi meteo per scaricare la previsione.",
                color = LocalAppColors.current.inkDim, fontSize = TextSize.s,
            )
        }
    }
}


/** Permesso "Consenti sempre": serve perché widget e notifiche seguano la posizione anche ad app chiusa. */
@Composable
fun BackgroundLocationRow() {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(Locator.hasBackground(ctx)) }
    val ask = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted = Locator.hasBackground(ctx) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        granted = Locator.hasBackground(ctx)
        onDispose { }
    }
    SettingRow(
        "Posizione anche ad app chiusa",
        if (granted) "Attiva: widget e notifiche seguono dove ti trovi"
        else "Per aggiornare widget e notifiche quando cambi città: scegli \"Consenti sempre\"",
        Icons.Filled.MyLocation,
        onClick = {
            if (!granted && Build.VERSION.SDK_INT >= 29) {
                ask.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            } else {
                try {
                    ctx.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
                } catch (e: Exception) { }
            }
        },
    ) {
        com.marco.mltheme.MLSwitch(checked = granted, onCheckedChange = null)
    }
}


/** Registro dei log: mostra, copia, condividi (per mandare gli errori allo sviluppatore). */
@Composable
private fun LogGroup() {
    val ctx = LocalContext.current
    val c = LocalAppColors.current
    var show by remember { mutableStateOf(false) }
    var verbose by remember { mutableStateOf(AppLog.verbose) }
    var text by remember { mutableStateOf("") }
    fun share() = try {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Registro MLMeteo")
            putExtra(Intent.EXTRA_TEXT, AppLog.tail(400))
        }, "Condividi il registro"))
    } catch (e: Exception) { }
    Group {
        SettingRow("Mostra registro", "Ultimi eventi: avvio, aggiornamenti, errori", Icons.Filled.Description,
            onClick = { text = AppLog.tail(300); show = true })
        Divider()
        SettingRow("Condividi registro", "Per mandarlo su Telegram o per email", Icons.Filled.Share, onClick = { share() })
        Divider()
        SwitchRow("Log dettagliato", "Registra anche gli aggiornamenti in background", Icons.Filled.BugReport, checked = verbose) {
            verbose = it; AppLog.setVerbose(ctx, it)
        }
    }
    if (show) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { show = false },
            containerColor = c.card,
            title = { Text("Registro", color = c.ink) },
            text = {
                Box(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(text.ifBlank { "Registro vuoto" }, color = c.ink, fontSize = 11.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, lineHeight = 14.sp)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("Registro MLMeteo", text))
                    }) { Text("Copia") }
                    TextButton(onClick = { share() }) { Text("Condividi") }
                    TextButton(onClick = { show = false }) { Text("Chiudi") }
                }
            },
            dismissButton = {
                TextButton(onClick = { AppLog.clear(); text = AppLog.tail(300) }) { Text("Svuota") }
            },
        )
    }
}
