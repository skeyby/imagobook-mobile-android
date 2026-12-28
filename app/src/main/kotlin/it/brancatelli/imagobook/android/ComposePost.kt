package it.brancatelli.imagobook.android

import android.os.Build
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.saveable.rememberSaveable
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
    var retry by remember(state.result) { mutableStateOf(false) }
    var stop by remember(state.busy) { mutableStateOf(false) }
    LibraryPicker(state, model)
    fun close() {
        when {
            state.busy == DraftWork.CAPTURE || state.stopping -> return
            state.busy == DraftWork.SEND -> { stop = true; return }
            state.addingCapture || state.busy in listOf(DraftWork.IMPORT, DraftWork.LIMITS, DraftWork.PICK) -> {
                model.returnToDraft()
                return
            }
        }
        if (state.draft != null && (state.result == null || state.result == Publication.Uncertain)) discard = true
        else model.close()
    }
    BackHandler { close() }
    val foreground = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val draft = state.draft
    val result = state.result
    val camera = draft == null || state.addingCapture
    val showDraft = !camera && (result == null || result == Publication.Uncertain)
    val media = draft?.media?.takeIf { showDraft }
    val photo = if (media != null && !media.video) {
        val context = LocalContext.current
        rememberAsyncImagePainter(remember(media) {
            ImageRequest.Builder(context).data(media.file).size(2048).build()
        })
    } else null
    val scroll = rememberScrollState()
    LaunchedEffect(draft?.sensitive) {
        if (draft?.sensitive == true) {
            withFrameNanos { }
            scroll.animateScrollTo(scroll.maxValue)
        }
    }
    Column(Modifier.fillMaxSize().background(feedBackground())
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        horizontalAlignment = Alignment.CenterHorizontally) {
        ComposerToolbar(state, photo, scroll, ::close, model::submit)
        if (showDraft && draft != null) {
            BoxWithConstraints(Modifier.weight(1f).widthIn(max = 720.dp).fillMaxWidth()) {
                val width = maxWidth
                val heightLimit = maxHeight * .75f
                Column(Modifier.fillMaxWidth().verticalScroll(scroll)) {
                    val active = foreground && !discard && state.editing
                    if (draft.items.size == 1) DraftPreview(draft.media, photo, width, heightLimit, active)
                    else key(draft.items.map { it.media.file }) {
                        val pager = rememberPagerState(initialPage = draft.index) { draft.items.size }
                        LaunchedEffect(draft.index) {
                            if (pager.currentPage != draft.index) pager.scrollToPage(draft.index)
                        }
                        LaunchedEffect(pager) {
                            snapshotFlow { pager.settledPage }.collect { page ->
                                if (page != model.state?.draft?.index) model.edit { copy(index = page) }
                            }
                        }
                        HorizontalPager(pager, userScrollEnabled = state.editing && state.busy == null,
                            key = { draft.items[it].media.file.path }) { page ->
                            val item = draft.items[page].media
                            val image = if (item.video) null else if (item == media) photo else {
                                val context = LocalContext.current
                                rememberAsyncImagePainter(remember(item) {
                                    ImageRequest.Builder(context).data(item.file).size(2048).build()
                                })
                            }
                            DraftPreview(item, image, width, heightLimit, active && page == draft.index)
                        }
                    }
                    DraftFields(draft, state, model)
                }
            }
        } else if (camera && state.busy != DraftWork.IMPORT) {
            PostCamera(model, Modifier.weight(1f).fillMaxWidth())
        } else {
            Column(Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
                if (result != null) Receipt(result, state, foreground, model, ::close)
            }
        }
        if (state.busy != null && state.busy != DraftWork.LOCATION && state.busy != DraftWork.CAPTURE) {
            val progress = state.progress
            if (progress != null) LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            val label = when {
                state.busy == DraftWork.CHECK -> stringResource(R.string.check_publication)
                state.busy != DraftWork.SEND -> stringResource(R.string.preparing)
                progress == null -> stringResource(R.string.sending)
                progress.bytes == progress.total -> stringResource(R.string.composer_waiting)
                else -> stringResource(R.string.upload_percent, (progress.fraction * 100).toInt())
            }
            Text(label, Modifier.padding(8.dp))
            if (state.busy == DraftWork.SEND) TextButton(onClick = ::close, enabled = !state.stopping) {
                Text(stringResource(R.string.composer_stop), color = MaterialTheme.colorScheme.error)
            }
        }
        if (result == Publication.Uncertain) {
            Text(stringResource(R.string.uncertain), Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { retry = true }) { Text(stringResource(R.string.review_retry)) }
        }
        state.issue?.let {
            Text(httpMessage(stringResource(it.message()), state.status), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth().background(captionPaper()).padding(14.dp))
        }
    }
    if (retry) AlertDialog(onDismissRequest = { retry = false },
        title = { Text(stringResource(R.string.possible_duplicate)) },
        text = { Text(stringResource(R.string.duplicate_note)) },
        confirmButton = { TextButton(onClick = model::allowRetry) {
            Text(stringResource(R.string.allow_retry), color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { retry = false }) { Text(stringResource(R.string.cancel_post)) } })
    if (stop) AlertDialog(onDismissRequest = { stop = false },
        title = { Text(stringResource(R.string.composer_stop_prompt)) },
        confirmButton = { TextButton(onClick = { stop = false; model.stop() }) {
            Text(stringResource(R.string.composer_stop), color = MaterialTheme.colorScheme.error)
        } },
        dismissButton = { TextButton(onClick = { stop = false }) { Text(stringResource(R.string.cancel_post)) } })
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
private fun ComposerToolbar(state: ComposeState, photo: AsyncImagePainter?, scroll: ScrollState,
                            close: () -> Unit, publish: () -> Unit) {
    val editor = state.draft != null && state.result == null && !state.addingCapture
    Box(Modifier.fillMaxWidth()) {
        if (photo != null && Build.VERSION.SDK_INT >= 31) {
            Image(photo, null, Modifier.matchParentSize().graphicsLayer {
                alpha = (1f - scroll.value / 140.dp.toPx()).coerceIn(0f, 1f)
            }.blur(22.dp), alpha = if (isSystemInDarkTheme()) .40f else .24f,
                contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
        }
        Row(Modifier.statusBarsPadding().fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val action = when {
                state.addingCapture -> R.string.back
                editor -> R.string.cancel_post
                else -> R.string.close_post
            }
            ToolbarAction(if (state.addingCapture) R.drawable.chevron_back else R.drawable.post_close,
                action, state.busy != DraftWork.SEND && state.busy != DraftWork.CAPTURE, close)
            Text(stringResource(if (state.draft == null || state.addingCapture) R.string.camera_title else R.string.new_post),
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
        Publication.Uncertain -> Unit // Remains in the disabled editor.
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
    UploadIssue.FULL -> R.string.attachments_full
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

@Composable
private fun LibraryPicker(state: ComposeState, model: PostComposer) {
    val single = rememberLauncherForActivityResult(PickVisualMedia()) { model.picked(listOfNotNull(it)) }
    val multiple = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { model.picked(it) }
    if (state.busy != DraftWork.PICK) return
    var launched by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (launched) return@LaunchedEffect
        launched = true
        try {
            if (state.pickerCapacity == 1) single.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo))
            else multiple.launch(PickVisualMediaRequest.Builder().setMediaType(PickVisualMedia.ImageAndVideo)
                .setMaxItems(state.pickerCapacity).setOrderedSelection(true).build())
        } catch (_: Exception) {
            model.picked(emptyList(), failed = true)
        }
    }
}
