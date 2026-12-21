package it.brancatelli.imagobook.android

import org.junit.Assert.*
import org.junit.Test

class FeedVideosTest {
    private val first = VideoId("a", "m")
    private val second = VideoId("b", "m")
    private val next = VideoFrame(second, 150, 500)
    private fun at(top: Int, height: Int = 400) = VideoFrame(first, top, height)

    @Test fun onlyTheRealViewportCountsForAutoplay() {
        assertNull(chooseVideo(listOf(at(801)), 1000, null))
        assertEquals(first, chooseVideo(listOf(at(800)), 1000, null))
        assertNull(chooseVideo(listOf(at(-201)), 1000, null))
        assertEquals(first, chooseVideo(listOf(at(-200)), 1000, null))
        assertEquals(first, chooseVideo(listOf(at(500, 3000)), 1000, null))
        assertNull(chooseVideo(listOf(at(501, 3000)), 1000, null))
        assertNull(chooseVideo(listOf(at(0)), 0, null))
    }

    @Test fun keepCurrentAtBothEdgesUntilThirtyPhysicalPixelsOutside() {
        for (top in listOf(-429, -390, 980, 1029)) {
            val frames = listOf(at(top), next)
            assertEquals(first, chooseVideo(frames, 1000, first))
            assertEquals(second, chooseVideo(frames, 1000, null))
        }
        for (top in listOf(-430, 1030))
            assertEquals(second, chooseVideo(listOf(at(top), next), 1000, first))
    }

    @Test fun selectionUsesTheVideoAndNotItsCaptionOrAPreviousPage() {
        assertEquals(second, chooseVideo(listOf(at(-160), next), 1000, null))
        assertEquals(first, chooseVideo(listOf(at(-160), next), 1000, first))
        assertNull(chooseVideo(listOf(at(-340)), 1000, VideoId("a", "previous")))
        assertNull(chooseVideo(emptyList(), 1000, first))
    }
}
