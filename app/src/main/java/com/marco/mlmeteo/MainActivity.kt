package com.marco.mlmeteo

import android.content.Intent

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

enum class Screen { HOME, SOURCES, PLACES, SETTINGS, APPEARANCE, HOME_ITEMS, UNITS, NOTIFICATIONS, API_KEYS, INFO, RADAR, WIDGETS, HOURLY }

object Nav {
    val stack = mutableStateListOf(Screen.HOME)
    /** Pagina della Home da mostrare (indice della località). */
    var page by mutableIntStateOf(0)
    fun go(s: Screen) { stack.add(s) }
    fun back(): Boolean = if (stack.size > 1) { stack.removeAt(stack.lastIndex); true } else false
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AppState.init(this)
        Notify.createChannels(this)
        Background.schedule(this)
        setContent { Root() }
        openFrom(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    /** Il widget può chiedere di aprire direttamente il radar. */
    private fun openFrom(i: Intent?) {
        if (i?.getStringExtra("open") == "radar" && Nav.stack.lastOrNull() != Screen.RADAR) Nav.go(Screen.RADAR)
        i?.removeExtra("open")
    }

    override fun onResume() {
        super.onResume()
        AppState.locate()
        AppState.refreshStartup()
    }
}

@Composable
fun Root() {
    val s = AppState.settings
    val places = AppState.places
    val current = places.getOrNull(Nav.page)?.let { AppState.forecasts[it.id] }
    MLTheme(s, weatherTintFor(current?.current?.code, current?.current?.isDay ?: true), current?.current) {
        val c = LocalAppColors.current
        // icone della barra di stato leggibili anche quando i colori del meteo diventano scuri
        val view = androidx.compose.ui.platform.LocalView.current
        SideEffect {
            (view.context as? android.app.Activity)?.window?.let { w ->
                val bars = androidx.core.view.WindowCompat.getInsetsController(w, view)
                bars.isAppearanceLightStatusBars = !c.dark
                bars.isAppearanceLightNavigationBars = !c.dark
            }
        }
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            AppState.locate()
            AppState.refreshAll()
        }
        val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(Unit) {
            val anyNotif = s.notifAlerts || s.notifRain || s.notifMorning || s.notifAfternoon || s.notifEvening || s.notifNight || s.notifStatus
            val sp = AppState.app.getSharedPreferences("mlmeteo_notif", android.content.Context.MODE_PRIVATE)
            if (anyNotif && android.os.Build.VERSION.SDK_INT >= 33 && !Notify.canPost(AppState.app) && !sp.getBoolean("asked", false)) {
                sp.edit().putBoolean("asked", true).apply()
                notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        LaunchedEffect(Unit) {
            if (s.useGps && !AppState.hasLocationPermission(AppState.app)) {
                permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
            } else {
                AppState.locate()
            }
            AppState.refreshStartup()
        }
        BackHandler(enabled = Nav.stack.size > 1) { Nav.back() }
        Box(Modifier.fillMaxSize().background(c.bg)) {
            AnimatedContent(
                targetState = Nav.stack.last(),
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "nav",
            ) { screen ->
                when (screen) {
                    Screen.HOME -> HomeScreen(onAskGps = {
                        permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                    })
                    Screen.SOURCES -> SourcesScreen()
                    Screen.PLACES -> PlacesScreen()
                    Screen.SETTINGS -> SettingsScreen()
                    Screen.APPEARANCE -> AppearanceScreen()
                    Screen.HOME_ITEMS -> HomeItemsScreen()
                    Screen.UNITS -> UnitsScreen()
                    Screen.NOTIFICATIONS -> NotificationsScreen()
                    Screen.API_KEYS -> ApiKeysScreen()
                    Screen.INFO -> InfoScreen()
                    Screen.RADAR -> RadarScreen()
                    Screen.WIDGETS -> WidgetsScreen()
                    Screen.HOURLY -> HourlyScreen()
                }
            }
            AppUpdateHost()
        }
    }
}
