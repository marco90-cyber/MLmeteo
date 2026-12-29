package com.marco.mlmeteo

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier

@OptIn(ExperimentalSharedTransitionApi::class)
private val LocalShared = compositionLocalOf<SharedTransitionScope?> { null }
private val LocalScreen = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Schermate che si aprono allargandosi dalla loro card della Home. */
private val Expanding = setOf(Screen.RADAR, Screen.HOURLY)

/** La card da cui si apre [screen] (e la schermata stessa): il riquadro passa dall'una all'altra. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.expandsTo(screen: Screen, placeId: String): Modifier {
    val shared = LocalShared.current ?: return this
    val visibility = LocalScreen.current ?: return this
    if (AppState.settings.animations == "off") return this
    return with(shared) {
        this@expandsTo.sharedBounds(
            rememberSharedContentState("$screen|$placeId"), visibility,
            clipInOverlayDuringTransition = OverlayClip(Round.l),
        )
    }
}

/** Mostra la schermata in cima a [Nav.stack], con l'animazione adatta; la Home ritrova il punto in cui era. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun AnimatedScreens(content: @Composable (Screen) -> Unit) {
    val holder = rememberSaveableStateHolder()
    // le schermate chiuse ripartono da capo la volta dopo
    LaunchedEffect(Nav.stack.size) { Screen.entries.filter { it !in Nav.stack }.forEach { holder.removeState(it.name) } }
    SharedTransitionLayout {
        AnimatedContent(
            targetState = Nav.stack.size to Nav.stack.last(),
            contentKey = { it.second },
            transitionSpec = { transition(initialState, targetState) },
            label = "nav",
        ) { (_, screen) ->
            CompositionLocalProvider(LocalShared provides this@SharedTransitionLayout, LocalScreen provides this@AnimatedContent) {
                holder.SaveableStateProvider(screen.name) {
                    val from = if (screen == Screen.HOURLY) HourlyNav.placeId else AppState.places.getOrNull(Nav.page)?.id.orEmpty()
                    Box(if (screen in Expanding) Modifier.expandsTo(screen, from).fillMaxSize() else Modifier.fillMaxSize()) { content(screen) }
                }
            }
        }
    }
}

private fun transition(from: Pair<Int, Screen>, to: Pair<Int, Screen>): ContentTransform {
    if (AppState.settings.animations == "off") return EnterTransition.None togetherWith ExitTransition.None
    if (from.second in Expanding || to.second in Expanding) return fadeIn(tween(300)) togetherWith fadeOut(tween(300))
    // avanti entra da destra, indietro da sinistra
    val side = if (to.first >= from.first) 1 else -1
    return (fadeIn(tween(260)) + slideInHorizontally(tween(300)) { side * it / 8 }) togetherWith
        (fadeOut(tween(200)) + slideOutHorizontally(tween(300)) { -side * it / 8 })
}
