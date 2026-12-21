package it.brancatelli.imagobook.android

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView

// The caller owns playback. Only the rendering surface changes windows.
@Composable
internal fun BoxScope.VideoSurface(
    player: Player,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    controls: (Boolean) -> Unit = {},
    cover: (() -> Unit)? = null,
    showOnOpen: Boolean = false,
    gestures: (@Composable BoxScope.(show: () -> Unit) -> Unit)? = null
) {
    if (fullscreen) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(player, lifecycle) {
            var resume = false
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_PAUSE -> {
                        resume = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                        player.pause()
                        player.volume = 0f
                    }
                    Lifecycle.Event.ON_RESUME -> if (resume) player.play()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
        Dialog(onDismissRequest = { onFullscreen(false) }, properties = DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false
        )) {
            val view = LocalView.current
            LaunchedEffect(view) {
                val window = (view.parent as DialogWindowProvider).window
                val bars = WindowCompat.getInsetsController(window, view)
                bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                bars.hide(WindowInsetsCompat.Type.systemBars())
            }
            DisposableEffect(view, player) {
                val listener = object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) { view.keepScreenOn = isPlaying }
                }
                view.keepScreenOn = player.isPlaying
                player.addListener(listener)
                onDispose {
                    view.keepScreenOn = false
                    player.removeListener(listener)
                }
            }
            val title = stringResource(R.string.fullscreen_video)
            Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().semantics { paneTitle = title }) {
                PlaybackControls(player, true, onFullscreen, controls, cover, true, null)
            }
        }
    } else {
        PlaybackControls(player, false, onFullscreen, controls, cover, showOnOpen, gestures)
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun BoxScope.PlaybackControls(
    player: Player,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    controls: (Boolean) -> Unit,
    cover: (() -> Unit)?,
    showOnOpen: Boolean,
    gestures: (@Composable BoxScope.(show: () -> Unit) -> Unit)?
) {
    val expand by rememberUpdatedState(onFullscreen)
    var view by remember { mutableStateOf<PlayerView?>(null) }
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(shown) { controls(shown) }
    AndroidView(factory = { context ->
        PlayerView(context).apply {
            setControllerAutoShow(gestures == null)
            setControllerAnimationEnabled(false)
            setShowPreviousButton(false)
            setShowNextButton(false)
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setFullscreenButtonClickListener { expand(it) }
            setFullscreenButtonState(fullscreen)
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                shown = visibility == View.VISIBLE
            })
        }.also {
            it.player = player
            if (gestures == null || showOnOpen) it.showController() else it.hideController()
            view = it
        }
    }, onRelease = {
        it.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
        it.player = null
    }, modifier = Modifier.matchParentSize())

    if (!shown) {
        gestures?.invoke(this) { view?.showController() }
        if (!fullscreen) VideoSound(player, Modifier.align(Alignment.TopEnd).padding(top = 42.dp))
    } else {
        Row(Modifier.align(Alignment.TopCenter).padding(top = 6.dp)) {
            VideoSound(player, Modifier)
            VideoAction(R.drawable.post_close, R.string.hide_controls) { view?.hideController() }
            if (cover != null) VideoAction(R.drawable.eye_slash, R.string.hide, cover)
        }
    }
}

@Composable
private fun VideoAction(icon: Int, label: Int, click: () -> Unit) {
    IconButton(onClick = click) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(32.dp)
            .background(Color.Black.copy(alpha = .64f), CircleShape).padding(6.dp), tint = Color.White)
    }
}
