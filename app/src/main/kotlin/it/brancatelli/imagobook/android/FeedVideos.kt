package it.brancatelli.imagobook.android

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import kotlin.math.abs
import kotlin.math.min

internal data class VideoId(val row: String, val media: String)
internal data class VideoFrame(val id: VideoId, val top: Int, val height: Int)

// All distances are in physical pixels relative to the list viewport, excluding captions.
internal fun chooseVideo(frames: List<VideoFrame>, viewport: Int, current: VideoId?): VideoId? {
    if (viewport <= 0) return null
    var best: VideoId? = null
    var bestScore = Float.NEGATIVE_INFINITY
    for ((id, top, height) in frames) {
        if (height <= 0) continue
        val bottom = top + height
        if (id == current && bottom > -30 && top < viewport + 30) return id
        val visible = min(bottom, viewport) - maxOf(top, 0)
        val fraction = visible.toFloat() / min(height, viewport)
        if (fraction < .5f) continue
        val score = fraction - .25f * abs(top + height / 2f - viewport / 2f) / viewport
        if (score > bestScore) {
            bestScore = score
            best = id
        }
    }
    return best
}

internal class FeedVideos {
    private val measured = mutableStateMapOf<String, VideoFrame>()
    var owner by mutableStateOf<VideoId?>(null)
        private set

    fun measure(frame: VideoFrame) { measured[frame.id.row] = frame }
    fun remove(id: VideoId) {
        if (measured[id.row]?.id == id) measured.remove(id.row)
    }

    fun select(id: VideoId) {
        if (measured[id.row]?.id == id) owner = id
    }

    // Keep pixel-level scroll changes out of composition.
    suspend fun track(list: LazyListState) {
        snapshotFlow {
            val layout = list.layoutInfo
            val start = layout.viewportStartOffset
            val frames = layout.visibleItemsInfo.mapNotNull { item ->
                val row = item.key as? String ?: return@mapNotNull null
                val frame = measured[row] ?: return@mapNotNull null
                // A comment's author and text precede its media in the same list item.
                frame.copy(top = item.offset - start + frame.top)
            }
            chooseVideo(frames, layout.viewportEndOffset - start, owner)
        }.collect { owner = it }
    }
}
