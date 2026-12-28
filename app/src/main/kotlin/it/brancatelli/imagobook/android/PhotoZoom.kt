package it.brancatelli.imagobook.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

internal data class Magnification(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    fun move(size: Size, focus: Offset, pan: Offset, factor: Float): Magnification {
        val next = (scale * factor).coerceIn(1f, 6f)
        val delta = focus + pan + (offset - focus) * (next / scale)
        val limit = (next - 1f) / 2f
        return Magnification(next, Offset(delta.x.coerceIn(-size.width * limit, size.width * limit),
            delta.y.coerceIn(-size.height * limit, size.height * limit)))
    }
}

private data class ZoomFrame(val painter: Painter, val center: Offset, val size: Size,
                             val transform: Magnification, val manual: Boolean)

private val LocalZoom = staticCompositionLocalOf<MutableState<ZoomFrame?>?> { null }

@Composable
internal fun ZoomHost(content: @Composable () -> Unit) {
    val zoom = remember { mutableStateOf<ZoomFrame?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        CompositionLocalProvider(LocalZoom provides zoom, content = content)
        val frame = zoom.value ?: return@Box
        BackHandler { zoom.value = null }
        val controls = if (frame.manual) Modifier.pointerInput(frame.painter) {
            detectTransformGestures { _, pan, scale, _ ->
                zoom.value?.let { zoom.value = it.copy(transform = it.transform.move(it.size, Offset.Zero, pan, scale)) }
            }
        } else Modifier
        Canvas(Modifier.matchParentSize().background(Color.Black.copy(alpha = .85f)).then(controls)) {
            val center = if (frame.manual) center else frame.center - origin
            val area = frame.size * frame.transform.scale
            val top = center + frame.transform.offset - Offset(area.width, area.height) / 2f
            translate(top.x, top.y) { with(frame.painter) { draw(area) } }
        }
        if (frame.manual) Row(Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
            .background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
            for ((label, factor) in listOf(R.string.zoom_out to .75f, R.string.zoom_in to 1.5f)) {
                TextButton(onClick = {
                    zoom.value = frame.copy(transform = frame.transform.move(frame.size, Offset.Zero, Offset.Zero, factor))
                }) { Text(stringResource(label)) }
            }
            TextButton(onClick = { zoom.value = null }) { Text(stringResource(R.string.close_view)) }
        }
    }
}

@Composable
internal fun Modifier.photoZoom(painter: Painter, like: MediaLike?): Modifier {
    val host = LocalZoom.current ?: return this
    var bounds by remember { mutableStateOf<LayoutCoordinates?>(null) }
    DisposableEffect(painter) {
        onDispose { if (host.value?.painter === painter) host.value = null }
    }
    val label = stringResource(R.string.zoom_photo)
    val toggle = like?.takeUnless { it.reaction.busy || it.reaction.mustRead }?.let {
        val action = stringResource(if (it.reaction.liked) R.string.unlike else R.string.like)
        CustomAccessibilityAction(action) { it.toggle(); true }
    }
    return onGloballyPositioned { bounds = it }.semantics {
        customActions = listOfNotNull(toggle, CustomAccessibilityAction(label) {
            val size = bounds?.size?.toSize() ?: return@CustomAccessibilityAction false
            host.value = ZoomFrame(painter, Offset.Zero, size, Magnification(2f), true)
            true
        })
    }.pointerInput(painter) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var moving = false
            var transform = Magnification()
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val fingers = event.changes.count { it.pressed }
                    if (fingers >= 2) {
                        moving = true
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val focus = event.calculateCentroid(useCurrent = false)
                        if (focus.isSpecified) {
                            transform = transform.move(size.toSize(), focus - center, event.calculatePan(), event.calculateZoom())
                            val position = bounds?.takeIf { it.isAttached }?.positionInRoot() ?: break
                            host.value = ZoomFrame(painter, position + center, size.toSize(), transform, false)
                        }
                    }
                    if (moving) event.changes.forEach { it.consume() }
                    if (moving && fingers < 2) break
                } while (fingers > 0)
            } finally {
                if (moving) host.value = null
            }
        }
    }
}
