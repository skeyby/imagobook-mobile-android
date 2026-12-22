package it.brancatelli.imagobook.android

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import kotlin.math.roundToInt

// The carousel is a direct child of the list row. Only the selected video competes for playback.
@Composable
internal fun MediaCarousel(
    items: List<Media>, pager: PagerState, row: String, videos: FeedVideos,
    active: Boolean, fullscreen: Boolean, onFullscreen: (Boolean) -> Unit, modifier: Modifier,
    firstAspect: MutableFloatState? = null, like: MediaLike? = null, cover: (() -> Unit)? = null,
    overlay: @Composable BoxScope.() -> Unit
) {
    if (fullscreen) {
        // Rotation can move the playing item outside the resized list's viewport.
        val container = LocalPinnableContainer.current
        DisposableEffect(container) {
            val handle = container?.pin()
            onDispose { handle?.release() }
        }
    }
    var controls by remember { mutableStateOf(false) }
    val aspects = remember(items, firstAspect) {
        items.mapIndexed { index, media ->
            if (index == 0 && firstAspect != null) firstAspect
            else mutableFloatStateOf(if (media.video && (media.width == null || media.height == null)) 16f / 9f else media.aspect)
        }
    }
    var top by remember { mutableIntStateOf(0) }
    var height by remember { mutableIntStateOf(0) }
    Box(modifier.onPlaced {
        top = it.positionInParent().y.roundToInt()
        height = it.size.height
    }) {
        HorizontalPager(pager, key = { items[it].id }, verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().aspectRatio(aspects[pager.currentPage.coerceIn(items.indices)].floatValue)
        ) { index ->
            val media = items[index]
            val aspect = aspects[index]
            key(media) {
                if (media.video && index == pager.settledPage) {
                    val id = VideoId(row, media.id)
                    DisposableEffect(id, top, height) {
                        videos.measure(VideoFrame(id, top, height))
                        onDispose { videos.remove(id) }
                    }
                    var requested by remember { mutableStateOf(false) }
                    if (active && (fullscreen || videos.owner == id)) {
                        Video(media, aspect, like, fullscreen, onFullscreen, requested, cover) { shown ->
                            controls = shown
                            if (shown) requested = false
                        }
                    } else Photo(media, aspect, like) {
                        requested = true
                        videos.select(id)
                    }
                } else Photo(media, aspect, like)
            }
        }
        if (!controls) overlay()
    }
}
