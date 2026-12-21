package it.brancatelli.imagobook.android

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage

@Composable
fun Modifier.likeGesture(reaction: Reaction, toggle: () -> Unit, single: (() -> Unit)? = null): Modifier {
    val action = stringResource(if (reaction.liked) R.string.unlike else R.string.like)
    val controls = stringResource(R.string.controls)
    val currentToggle by rememberUpdatedState(toggle)
    val enabled = !reaction.busy && !reaction.mustRead
    return this.semantics {
        if (enabled) customActions = listOf(CustomAccessibilityAction(action) { currentToggle(); true })
        if (single != null) onClick(controls) { single(); true }
    }.pointerInput(enabled, single != null) {
        detectTapGestures(
            onTap = if (single != null) ({ single() }) else null,
            onDoubleTap = if (enabled) ({ currentToggle() }) else null
        )
    }
}

@Composable
fun Photo(media: Media, reaction: Reaction, toggle: () -> Unit) {
    val url = if (media.video) media.safePreview else mediaUrl(media.url)
    var attempt by remember { mutableIntStateOf(0) }
    var aspect by remember { mutableFloatStateOf(media.aspect) }
    var loaded by remember(attempt) { mutableStateOf(false) }
    var failed by remember(attempt) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(Color(0xff29292c)), contentAlignment = Alignment.Center) {
        when {
            url == null && media.video -> Text(stringResource(R.string.video), color = Color.White)
            failed || url == null -> MediaError { attempt++ }
            else -> key(attempt) {
                AsyncImage(url, media.alt ?: stringResource(if (media.video) R.string.video else R.string.photo),
                    if (loaded && !media.video) Modifier.matchParentSize().likeGesture(reaction, toggle)
                    else Modifier.matchParentSize(), contentScale = ContentScale.Fit,
                    onSuccess = { result ->
                        loaded = true
                        val image = result.result.image
                        if (image.width > 0 && image.height > 0) aspect = image.width.toFloat() / image.height
                    }, onError = { failed = true })
            }
        }
    }
}

@Composable
private fun MediaError(retry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.media_failed), color = Color.White)
        Button(onClick = retry) { Text(stringResource(R.string.retry)) }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun Video(media: Media, reaction: Reaction, toggle: () -> Unit, controls: (Boolean) -> Unit) {
    var view by remember { mutableStateOf<PlayerView?>(null) }
    var shown by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var aspect by remember { mutableFloatStateOf(media.aspect) }
    var failed by remember(attempt) { mutableStateOf(false) }
    var sound by remember(attempt) { mutableStateOf(false) }
    DisposableEffect(attempt) {
        val url = mediaUrl(media.url)
        val current = if (url == null) null else ExoPlayer.Builder(context).build()
        if (current != null && url != null) {
            current.volume = 0f
            current.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    shown = false
                    controls(false)
                    failed = true
                }
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.height > 0 && videoSize.width > 0)
                        aspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            })
            current.setMediaItem(MediaItem.fromUri(url))
            current.prepare()
            current.playWhenReady = true
            player = current
        } else failed = true
        onDispose {
            current?.release()
            controls(false)
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(Color.Black), contentAlignment = Alignment.Center) {
        if (failed) MediaError { attempt++ }
        else {
            AndroidView(factory = {
                PlayerView(it).apply {
                    setControllerAutoShow(false)
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        shown = visibility == android.view.View.VISIBLE
                        controls(shown)
                    })
                }
            }, update = { view = it; it.player = player }, modifier = Modifier.matchParentSize())
            if (!shown) {
                val label = media.alt ?: stringResource(R.string.video)
                Box(Modifier.matchParentSize().semantics { contentDescription = label }
                    .likeGesture(reaction, toggle) { view?.showController() })
            }
            IconButton(onClick = {
                sound = !sound
                player?.volume = if (sound) 1f else 0f
            }, modifier = Modifier.align(Alignment.TopEnd).padding(top = 42.dp)) {
                Icon(painterResource(if (sound) R.drawable.volume_on else R.drawable.volume_off),
                    stringResource(if (sound) R.string.sound_off else R.string.sound_on),
                    modifier = Modifier.background(Color.Black.copy(alpha = .64f), androidx.compose.foundation.shape.CircleShape)
                        .padding(6.dp), tint = Color.White)
            }
        }
    }
}
