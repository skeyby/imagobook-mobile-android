package it.brancatelli.imagobook.android

import android.content.pm.ActivityInfo
import android.graphics.ColorSpace
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutBoundsHolder
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.BitmapImage
import coil3.Image

// Inspect the decoded pixels, not the attachment MIME type. An Ultra HDR JPEG
// can have a PQ or HLG AVIF preview without a gain map.
internal fun Image.isHdrPhoto(): Boolean {
    if (Build.VERSION.SDK_INT < 34 || this !is BitmapImage) return false
    return bitmap.hasGainmap() ||
        bitmap.colorSpace == ColorSpace.get(ColorSpace.Named.BT2020_PQ) ||
        bitmap.colorSpace == ColorSpace.get(ColorSpace.Named.BT2020_HLG)
}

internal class HdrPhotos {
    val viewport = LayoutBoundsHolder()
    var visibleCount by mutableIntStateOf(0)
}

internal val LocalHdrPhotos = staticCompositionLocalOf<HdrPhotos?> { null }

@Composable
internal fun rememberHdrPhotos(
    supported: Boolean = LocalView.current.display?.isHdr == true
): HdrPhotos? {
    if (Build.VERSION.SDK_INT < 34 || !supported) return null
    val window = LocalActivity.current?.window ?: return null
    val photos = remember(window) { HdrPhotos() }
    // One window can show several photos. Only the last one leaving restores its mode.
    if (photos.visibleCount > 0) {
        LifecycleResumeEffect(window) {
            val previous = window.colorMode
            window.colorMode = ActivityInfo.COLOR_MODE_HDR
            onPauseOrDispose { window.colorMode = previous }
        }
    }
    return photos
}

@Composable
internal fun Modifier.trackHdrPhoto(): Modifier {
    val photos = LocalHdrPhotos.current ?: return this
    var visible by remember { mutableStateOf(false) }
    if (visible) {
        DisposableEffect(photos) {
            photos.visibleCount++
            onDispose { photos.visibleCount-- }
        }
    }
    return onVisibilityChanged(minFractionVisible = 0f, viewportBounds = photos.viewport) { visible = it }
}
