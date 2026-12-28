package it.brancatelli.imagobook.android

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import coil3.compose.AsyncImage

internal class MediaLike(val reaction: Reaction, val toggle: () -> Unit)

@Composable
private fun Modifier.mediaGestures(like: MediaLike?, single: (() -> Unit)? = null, photo: Boolean = false): Modifier {
    val controls = stringResource(if (photo) R.string.open_post else R.string.controls)
    if (like == null) return if (single == null) this else clickable(onClickLabel = controls, onClick = single)
    val reaction = like.reaction
    val action = stringResource(if (reaction.liked) R.string.unlike else R.string.like)
    val currentToggle by rememberUpdatedState(like.toggle)
    val currentSingle by rememberUpdatedState(single)
    val enabled = !reaction.busy && !reaction.mustRead
    return this.semantics {
        if (enabled && !photo) customActions = listOf(CustomAccessibilityAction(action) { currentToggle(); true })
        if (single != null) onClick(controls) { single(); true }
    }.pointerInput(enabled, single != null) {
        detectTapGestures(
            onTap = if (single != null) ({ currentSingle?.invoke() }) else null,
            onDoubleTap = { if (enabled) currentToggle() }
        )
    }
}

@Composable
internal fun Photo(media: Media, aspect: MutableFloatState, like: MediaLike?, selected: Boolean,
                   open: ((String) -> Unit)? = null, play: (() -> Unit)? = null) {
    // Only a revealed photo may fall back to the original. Never pass a video stream to Coil.
    val original = if (media.video) null else mediaUrl(media.url)
    val preview = media.safePreview?.takeUnless { it == original }
    var attempt by remember { mutableIntStateOf(0) }
    var fallback by remember(attempt) { mutableStateOf(false) }
    val url = if (fallback || media.video) preview else original
    var loaded by remember(attempt) { mutableStateOf(false) }
    var failed by remember(attempt) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().aspectRatio(aspect.floatValue).background(Color(0xff29292c)), contentAlignment = Alignment.Center) {
        when {
            (url == null || failed) && media.video -> Text(stringResource(R.string.video), color = Color.White)
            failed || url == null -> MediaError { attempt++ }
            else -> key(attempt, url) {
                var hdr by remember { mutableStateOf(false) }
                var painter by remember { mutableStateOf<androidx.compose.ui.graphics.painter.Painter?>(null) }
                val imageModifier = Modifier.matchParentSize()
                val frame = if (selected && hdr) imageModifier.trackHdrPhoto() else imageModifier
                AsyncImage(url, if (media.video) null else media.alt ?: stringResource(R.string.photo),
                    if (loaded && !media.video) {
                        val tap = open?.let { action -> { action(media.id) } }
                        val gestures = frame.mediaGestures(like, tap, photo = true)
                        if (selected && painter != null) gestures.photoZoom(painter!!, like) else gestures
                    } else frame,
                    contentScale = ContentScale.Fit,
                    onSuccess = { result ->
                        loaded = true
                        painter = result.painter
                        val image = result.result.image
                        hdr = image.isHdrPhoto()
                        if ((!media.video || media.width == null || media.height == null) &&
                            image.width > 0 && image.height > 0) aspect.floatValue = image.width.toFloat() / image.height
                    }, onError = { result ->
                        if (!media.video && !fallback && preview != null &&
                            result.result.throwable.isOversized()) fallback = true else failed = true
                    })
            }
        }
        if (play != null) {
            val label = media.alt ?: stringResource(R.string.video)
            Box(Modifier.matchParentSize().semantics { contentDescription = label }.mediaGestures(like, play))
        }
    }
}

@Composable
private fun MediaError(@StringRes message: Int = R.string.media_failed, retry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(message), color = Color.White)
        Button(onClick = retry) { Text(stringResource(R.string.retry)) }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun videoPlayer(context: Context): ExoPlayer {
    val renderers = DefaultRenderersFactory(context).setMediaCodecSelector { mime, secure, tunneling ->
        val codecs = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
        // Goldfish can initialize successfully and then fail on the first AVC buffers.
        // Keep it available if there is no other decoder for this request.
        if (mime == MimeTypes.VIDEO_H264) codecs.sortedBy { it.name == "c2.goldfish.h264.decoder" }
        else codecs
    }
    return ExoPlayer.Builder(context, renderers).build().apply { volume = 0f }
}

internal val LocalFeedPlayer = staticCompositionLocalOf<(Context, String) -> ExoPlayer> {
    { context, url -> videoPlayer(context).apply { setMediaItem(MediaItem.fromUri(url)) } }
}

@Composable
internal fun Video(media: Media, aspect: MutableFloatState, like: MediaLike?,
          fullscreen: Boolean, onFullscreen: (Boolean) -> Unit, requested: Boolean,
          cover: (() -> Unit)?, controls: (Boolean) -> Unit) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    val url = remember(media.url) { mediaUrl(media.url) }
    val createPlayer = LocalFeedPlayer.current
    val current = remember(attempt, url) { url?.let { createPlayer(context, it) } }
    var errorMessage by remember(attempt) { mutableStateOf<Int?>(null) }
    DisposableEffect(current) {
        if (current != null) {
            current.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    onFullscreen(false)
                    controls(false)
                    errorMessage = when (error.errorCode) {
                        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
                        PlaybackException.ERROR_CODE_DECODING_FAILED,
                        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
                        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
                        PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED -> R.string.video_decode_failed
                        else -> R.string.media_failed
                    }
                }
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.height > 0 && videoSize.width > 0)
                        aspect.floatValue = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            })
            current.prepare()
            current.playWhenReady = true
        } else errorMessage = R.string.media_failed
        onDispose {
            onFullscreen(false)
            current?.release()
            controls(false)
        }
    }
    Box(Modifier.fillMaxWidth().aspectRatio(aspect.floatValue).background(Color.Black), contentAlignment = Alignment.Center) {
        val message = errorMessage
        if (message != null) MediaError(message) { attempt++ }
        else if (current != null) {
            val label = media.alt ?: stringResource(R.string.video)
            VideoSurface(current, fullscreen, onFullscreen, controls, cover, requested) { show ->
                Box(Modifier.matchParentSize().semantics { contentDescription = label }
                    .mediaGestures(like, show))
            }
        }
    }
}

@Composable
internal fun VideoSound(player: Player, modifier: Modifier) {
    var hasAudio by remember(player) { mutableStateOf(player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) }
    var sound by remember(player) { mutableStateOf(player.volume > 0f) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                hasAudio = tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
            }
            override fun onVolumeChanged(volume: Float) { sound = volume > 0f }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    if (hasAudio) {
        IconButton(onClick = { player.volume = if (player.volume > 0f) 0f else 1f }, modifier = modifier) {
            Icon(painterResource(if (sound) R.drawable.volume_on else R.drawable.volume_off),
                stringResource(if (sound) R.string.sound_off else R.string.sound_on),
                modifier = Modifier.background(Color.Black.copy(alpha = .64f), androidx.compose.foundation.shape.CircleShape)
                    .padding(6.dp), tint = Color.White)
        }
    }
}
