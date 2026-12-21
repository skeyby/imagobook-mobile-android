package it.brancatelli.imagobook.android

import android.os.Build
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import kotlinx.coroutines.delay

@Composable
internal fun ComposePost(state: ComposeState, model: PostComposer) {
    var discard by remember { mutableStateOf(false) }
    fun close() {
        if (state.busy == DraftWork.SEND) return
        if (state.draft != null && (state.result == null || state.result == Publication.Uncertain)) discard = true
        else model.close()
    }
    BackHandler { close() }
    val foreground = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val draft = state.draft
    val result = state.result
    val media = draft?.media?.takeIf { result == null }
    val photo = if (media != null && !media.video) {
        val context = LocalContext.current
        rememberAsyncImagePainter(remember(media) {
            ImageRequest.Builder(context).data(media.file).size(2048).build()
        })
    } else null
    val scroll = key(media) { rememberScrollState() }
    Column(Modifier.fillMaxSize().background(feedBackground())
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        horizontalAlignment = Alignment.CenterHorizontally) {
        ComposerToolbar(state, photo, scroll, ::close, model::submit)
        if (draft != null && result == null) {
            BoxWithConstraints(Modifier.weight(1f).widthIn(max = 720.dp).fillMaxWidth()) {
                val width = maxWidth
                val heightLimit = maxHeight * .75f
                Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
                    DraftPreview(draft.media, photo, width, heightLimit,
                        foreground && !discard && state.busy != DraftWork.SEND)
                    DraftFields(draft, state, model)
                }
            }
        } else {
            Column(Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                if (result != null) Receipt(result, state, foreground, model, ::close)
                else if (state.busy == null) MediaSources(model)
            }
        }
        if (state.busy != null && state.busy != DraftWork.LOCATION) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = LocalContentColor.current)
            val label = when (state.busy) {
                DraftWork.SEND -> R.string.sending
                DraftWork.IMPORT -> R.string.preparing
                else -> R.string.check_publication
            }
            Text(stringResource(label), Modifier.padding(12.dp))
        }
        state.issue?.let {
            Text(httpMessage(stringResource(it.message()), state.status), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth().background(captionPaper()).padding(14.dp))
        }
    }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text(stringResource(R.string.discard_question)) },
        text = { Text(stringResource(R.string.discard_message)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = {
                    discard = false
                    model.close(discard = true)
                    model.open()
                }) { Text(stringResource(R.string.discard_reselect), color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = { model.close(discard = true) }) {
                    Text(stringResource(R.string.discard_draft), color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = { discard = false }) { Text(stringResource(R.string.keep_draft)) }
            }
        }
    )
}

@Composable
private fun MediaSources(model: PostComposer) {
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> uri?.let(model::select) }
    val photo = rememberLauncherForActivityResult(TakePicture(), model::finishCapture)
    val video = rememberLauncherForActivityResult(CaptureVideo(), model::finishCapture)
    fun launch(action: () -> Unit) {
        try { action() } catch (_: Exception) { model.unavailable() }
    }
    CircleFrame(88.dp) { Icon(painterResource(R.drawable.camera), null) }
    Button(onClick = { launch { photo.launch(model.beginCapture(false)) } }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.take_photo))
    }
    OutlinedButton(onClick = { launch { video.launch(model.beginCapture(true)) } }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.record_video))
    }
    OutlinedButton(onClick = { launch { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) } },
        modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.pick_media)) }
}

@Composable
private fun ComposerToolbar(state: ComposeState, photo: AsyncImagePainter?, scroll: ScrollState,
                            close: () -> Unit, publish: () -> Unit) {
    val editor = state.draft != null && state.result == null
    Box(Modifier.fillMaxWidth()) {
        if (photo != null && Build.VERSION.SDK_INT >= 31) {
            Image(photo, null, Modifier.matchParentSize().graphicsLayer {
                alpha = (1f - scroll.value / 140.dp.toPx()).coerceIn(0f, 1f)
            }.blur(22.dp), alpha = if (isSystemInDarkTheme()) .40f else .24f,
                contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        }
        Row(Modifier.statusBarsPadding().fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ToolbarAction(R.drawable.post_close, if (editor) R.string.cancel_post else R.string.close_post,
                state.busy != DraftWork.SEND, close)
            Text(stringResource(if (state.draft == null) R.string.create_post else R.string.new_post),
                Modifier.weight(1f).padding(horizontal = 6.dp).semantics { heading() },
                textAlign = TextAlign.Center, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (editor) ToolbarAction(R.drawable.post_send, R.string.publish, state.canPublish, publish)
            else Spacer(Modifier.size(48.dp))
        }
    }
}

@Composable
private fun ToolbarAction(icon: Int, label: Int, enabled: Boolean, action: () -> Unit) {
    Box(Modifier.size(48.dp).alpha(if (enabled) 1f else .45f).clip(CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = action), contentAlignment = Alignment.Center) {
        CircleFrame(44.dp) { Icon(painterResource(icon), stringResource(label)) }
    }
}

@Composable
private fun DraftPreview(media: DraftFile, photo: AsyncImagePainter?, width: Dp, maxPhotoHeight: Dp, active: Boolean) {
    val shape = RoundedCornerShape(4.dp)
    val edge = LocalContentColor.current.copy(alpha = .2f)
    var videoError by remember(media) { mutableStateOf(false) }
    var aspect by remember(media) { mutableFloatStateOf(16f / 9f) }
    val imageState = photo?.state?.collectAsState()?.value
    Box(Modifier.fillMaxWidth().clip(shape).border(Dp.Hairline, edge, shape),
        contentAlignment = Alignment.Center) {
        when {
            videoError || imageState is AsyncImagePainter.State.Error ->
                Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.media_failed))
                    TextButton(onClick = { videoError = false; photo?.restart() }) { Text(stringResource(R.string.retry)) }
                }
            photo != null -> {
                val image = (imageState as? AsyncImagePainter.State.Success)?.result?.image
                val ratio = if (image != null && image.width > 0 && image.height > 0)
                    image.width.toFloat() / image.height else 1f
                Image(photo, stringResource(R.string.photo), Modifier.fillMaxWidth().height(minOf(width / ratio, maxPhotoHeight)),
                    contentScale = ContentScale.Fit)
                if (image == null) CircularProgressIndicator()
            }
            else -> Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(Color.Black)) {
                if (active) DraftVideo(media, { aspect = it }, { videoError = true })
            }
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun DraftVideo(media: DraftFile, onAspect: (Float) -> Unit, fail: () -> Unit) {
    val context = LocalContext.current
    val player = remember(media) { videoPlayer(context) }
    DisposableEffect(player) {
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0)
                    onAspect(videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height)
            }
            override fun onPlayerError(error: PlaybackException) { fail() }
        })
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(media.file)))
        player.prepare()
        onDispose { player.release() }
    }
    var fullscreen by remember(player) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        VideoSurface(player, fullscreen, { fullscreen = it })
    }
}

@Composable
private fun Receipt(result: Publication, state: ComposeState, foreground: Boolean, model: PostComposer, close: () -> Unit) {
    val title = when (result) {
        Publication.Published -> R.string.published
        Publication.Uncertain -> R.string.uncertain
        is Publication.Accepted -> R.string.accepted
    }
    Text(stringResource(title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    when (result) {
        Publication.Published -> LaunchedEffect(model) { model.close() }
        Publication.Uncertain -> {
            Text(stringResource(R.string.duplicate_note))
            OutlinedButton(onClick = model::allowRetry) { Text(stringResource(R.string.allow_retry)) }
        }
        is Publication.Accepted -> {
            Text(stringResource(if (result.id == null) R.string.no_monitor else R.string.pending_note))
            if (result.id != null) {
                LaunchedEffect(result.id, state.issue, foreground) {
                    if (foreground && state.issue == null) while (true) {
                        delay(5000)
                        if (model.state?.issue != null) break
                        model.checkStatus()
                    }
                }
                OutlinedButton(onClick = model::checkStatus, enabled = state.busy == null) {
                    Text(stringResource(R.string.check_publication))
                }
            }
        }
    }
    Button(onClick = close) { Text(stringResource(R.string.close_post)) }
}

private fun UploadIssue.message() = when (this) {
    UploadIssue.IMPORT -> R.string.error_import
    UploadIssue.CAMERA -> R.string.error_camera
    UploadIssue.PREFLIGHT -> R.string.error_preflight
    UploadIssue.DISABLED -> R.string.error_files_disabled
    UploadIssue.NO_VIDEO -> R.string.error_video_disabled
    UploadIssue.TOO_LARGE -> R.string.error_too_large
    UploadIssue.EMAIL -> R.string.error_verify_email
    UploadIssue.RATE -> R.string.error_rate
    UploadIssue.REFUSED -> R.string.error_rejected
    UploadIssue.CHECK -> R.string.error_monitor
    UploadIssue.PROCESSING -> R.string.error_processing
}
