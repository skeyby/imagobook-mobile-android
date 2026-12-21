package it.brancatelli.imagobook.android

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.ZoomState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import java.text.NumberFormat
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val recordRed = Color(0xffff3b30)
private val cameraShade = Color.Black.copy(alpha = .65f)

@Composable
internal fun PostCamera(model: PostComposer, modifier: Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val resumed = owner.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    var allowed by remember { mutableStateOf(hasCamera && granted(Manifest.permission.CAMERA)) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val permission = rememberLauncherForActivityResult(RequestPermission()) { allowed = it }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri -> uri?.let(model::select) }
    LaunchedEffect(resumed) {
        if (hasCamera && resumed) {
            allowed = granted(Manifest.permission.CAMERA)
            if (!allowed && !requested) {
                requested = true
                permission.launch(Manifest.permission.CAMERA)
            }
        }
    }

    val session = remember(allowed, owner, attempt) {
        if (allowed) CameraSession(context, owner, model) else null
    }
    val busy = model.state?.busy == DraftWork.CAPTURE
    // Permission results can arrive before ON_RESUME. Only resume this recording request.
    var startVideo by remember(session) { mutableStateOf(false) }
    val microphone = rememberLauncherForActivityResult(RequestPermission()) { granted ->
        if (session?.video == true) {
            if (granted) startVideo = true else session.message = R.string.microphone_denied
        }
    }
    LaunchedEffect(session, resumed, startVideo) {
        if (resumed && session != null) {
            if (session.message == R.string.microphone_denied && granted(Manifest.permission.RECORD_AUDIO))
                session.message = null
            if (startVideo) {
                startVideo = false
                if (session.video) session.capture()
            }
        }
    }
    DisposableEffect(session) {
        session?.start()
        onDispose { session?.dispose() }
    }
    LaunchedEffect(session, resumed, session?.streaming) {
        if (session != null && resumed && !session.streaming) {
            delay(10000)
            session.timeout()
        }
    }

    fun settings() {
        try {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)))
        } catch (_: ActivityNotFoundException) { model.unavailable() }
    }
    fun shutter() {
        when {
            session == null -> return
            session.recordingStarted -> session.stop()
            busy -> return
            session.video && !granted(Manifest.permission.RECORD_AUDIO) ->
                microphone.launch(Manifest.permission.RECORD_AUDIO)
            else -> session.capture()
        }
    }
    fun library() {
        try { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageAndVideo)) }
        catch (_: Exception) { model.unavailable() }
    }

    BoxWithConstraints(modifier) {
        // Keep the same PreviewView when the controls move to the side in landscape.
        val wide = maxWidth > maxHeight && maxWidth >= 440.dp
        val inset = if (wide) Modifier.padding(end = 256.dp) else Modifier.padding(bottom = 172.dp)
        Box(Modifier.fillMaxSize().then(inset).background(Color.Black).clipToBounds(),
            contentAlignment = Alignment.Center) {
            if (session != null) {
                key(session) {
                    AndroidView(factory = { session.preview }, modifier = Modifier.fillMaxSize())
                    FocusMarker(session)
                }
                val zoom = session.zoom
                if (session.streaming && (!busy || session.recordingStarted) &&
                    zoom != null && zoom.minZoomRatio < zoom.maxZoomRatio)
                    ZoomControls(zoom, session::zoomTo, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
            }
            val issue = when {
                !hasCamera -> R.string.camera_unavailable
                session == null && requested && resumed -> R.string.camera_denied
                session?.failed == true -> R.string.camera_unavailable
                else -> session?.message
            }
            when {
                issue != null -> Column(Modifier.padding(16.dp).clip(RoundedCornerShape(12.dp))
                    .background(cameraShade).verticalScroll(rememberScrollState()).padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(issue), color = Color.White,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                    if (hasCamera && !busy) TextButton(onClick = {
                        when (issue) {
                            R.string.camera_denied, R.string.microphone_denied -> settings()
                            R.string.camera_unavailable -> attempt++
                            else -> session?.message = null
                        }
                    }) {
                        Text(stringResource(when (issue) {
                            R.string.camera_denied, R.string.microphone_denied -> R.string.open_settings
                            R.string.camera_unavailable -> R.string.retry
                            else -> R.string.close_post
                        }), color = Color.White)
                    }
                }
                session?.streaming != true || busy && !session.recordingStarted ->
                    CircularProgressIndicator(color = Color.White)
            }
        }
        val panel = if (wide) Modifier.align(Alignment.CenterEnd).width(256.dp)
            else Modifier.align(Alignment.BottomCenter).fillMaxWidth()
        CameraControls(session, busy, ::library, ::shutter, panel.padding(bottom = if (wide) 0.dp else 20.dp))
    }
}

@Composable
private fun BoxScope.FocusMarker(session: CameraSession) {
    val focus = session.focus ?: return
    val point = focus.point
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(focus) {
        opacity.snapTo(1f)
        delay(650)
        opacity.animateTo(0f, tween(300))
    }
    Box(Modifier.align(Alignment.TopStart).absoluteOffset {
        IntOffset(point.x.roundToInt() - 30.dp.roundToPx(), point.y.roundToInt() - 30.dp.roundToPx())
    }.size(60.dp).alpha(opacity.value).border(1.5.dp, Color(0xffffd60a), RoundedCornerShape(6.dp)))
}

@Composable
private fun ZoomControls(zoom: ZoomState, change: (Float) -> Unit, modifier: Modifier) {
    val ratio = zoom.zoomRatio
    val label = remember(ratio) { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(ratio) + "×" }
    Row(modifier.clip(CircleShape).background(cameraShade), verticalAlignment = Alignment.CenterVertically) {
        ZoomButton("−", R.string.zoom_out, ratio > zoom.minZoomRatio) { change(ratio / 1.25f) }
        ZoomButton(label, R.string.zoom_reset, true) { change(1f) }
        ZoomButton("+", R.string.zoom_in, ratio < zoom.maxZoomRatio) { change(ratio * 1.25f) }
    }
}

@Composable
private fun ZoomButton(text: String, description: Int, enabled: Boolean, click: () -> Unit) {
    val reset = description == R.string.zoom_reset
    val label = stringResource(description)
    Box(Modifier.sizeIn(minWidth = if (reset) 54.dp else 48.dp, minHeight = 48.dp)
        .clickable(enabled = enabled, role = Role.Button, onClick = click)
        .semantics { contentDescription = label; if (reset) stateDescription = text },
        contentAlignment = Alignment.Center) {
        Text(text, color = Color.White.copy(alpha = if (enabled) 1f else .4f),
            fontSize = if (reset) 15.sp else 22.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun CameraControls(session: CameraSession?, busy: Boolean, library: () -> Unit,
                           shutter: () -> Unit, modifier: Modifier) {
    val ink = LocalContentColor.current
    val video = session?.video == true
    val recording = session?.recordingStarted == true
    val ready = session?.streaming == true && !busy
    Column(modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.widthIn(max = 240.dp).fillMaxWidth().selectableGroup()
            .clip(RoundedCornerShape(10.dp)).background(ink.copy(alpha = .09f)).padding(2.dp)) {
            for (movie in listOf(false, true)) {
                val selected = movie == video
                val fill = if (!selected) Color.Transparent else if (isSystemInDarkTheme()) Color(0xff626266) else Color.White
                Box(Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(8.dp)).background(fill)
                    .selectable(selected, enabled = ready, role = Role.RadioButton) { session?.mode(movie) },
                    contentAlignment = Alignment.Center) {
                    Text(stringResource(if (movie) R.string.video else R.string.photo),
                        color = ink.copy(alpha = if (ready || recording) 1f else .45f), fontSize = 14.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            CircleFrame(52.dp, Modifier.alpha(if (busy) .3f else 1f)
                .clickable(enabled = !busy, role = Role.Button, onClick = library)) {
                Icon(painterResource(R.drawable.library), stringResource(R.string.pick_media))
            }
            val label = stringResource(when {
                recording -> R.string.stop_recording
                video -> R.string.record_video
                else -> R.string.take_photo
            })
            Box(Modifier.size(76.dp).alpha(if (recording || ready) 1f else .3f).clip(CircleShape)
                .border(3.dp, ink, CircleShape)
                .clickable(enabled = recording || ready, role = Role.Button, onClick = shutter)
                .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                if (recording) Box(Modifier.size(30.dp).background(recordRed, RoundedCornerShape(6.dp)))
                else Box(Modifier.size(62.dp).background(if (video) recordRed else ink, CircleShape))
            }
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                if (recording) Box(Modifier.size(20.dp).border(2.dp, recordRed, CircleShape)
                    .padding(5.dp).background(recordRed, CircleShape))
            }
        }
    }
}
