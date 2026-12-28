package it.brancatelli.imagobook.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

// The carousel is a direct child of the list row. Only the selected video competes for playback.
@Composable
internal fun MediaCarousel(
    items: List<Media>, pager: PagerState, row: String, videos: FeedVideos,
    active: Boolean, fullscreen: Boolean, onFullscreen: (Boolean) -> Unit, modifier: Modifier,
    open: ((String) -> Unit)? = null, firstAspect: MutableFloatState? = null, like: MediaLike? = null, cover: (() -> Unit)? = null,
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
                val selected = active && !fullscreen && index == pager.currentPage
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
                    } else Photo(media, aspect, like, selected) {
                        requested = true
                        videos.select(id)
                    }
                } else Photo(media, aspect, like, selected, open = open)
            }
        }
        if (!controls) overlay()
    }
}

@Composable
internal fun CarouselPages(pager: PagerState, mixed: Boolean, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val count = pager.pageCount
    val current = pager.currentPage
    val label = stringResource(if (mixed) R.string.attachment_position else R.string.photo_position,
        current + 1, count)
    @Composable
    fun Arrow(next: Boolean) {
        val destination = current + if (next) 1 else -1
        val enabled = destination in 0 until count
        val action = when {
            mixed && next -> R.string.next_attachment
            mixed -> R.string.previous_attachment
            next -> R.string.next_photo
            else -> R.string.previous_photo
        }
        IconButton(onClick = { scope.launch { pager.animateScrollToPage(destination) } }, enabled = enabled) {
            Icon(painterResource(R.drawable.chevron_back), stringResource(action),
                Modifier.size(18.dp).rotate(if (next) 180f else 0f),
                tint = Color.White.copy(alpha = if (enabled) 1f else .38f))
        }
    }
    Row(modifier.clip(CircleShape).background(Color.Black.copy(alpha = .65f)),
        verticalAlignment = Alignment.CenterVertically) {
        Arrow(next = false)
        Text(stringResource(R.string.position, current + 1, count),
            Modifier.clearAndSetSemantics { contentDescription = label },
            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Arrow(next = true)
    }
}
