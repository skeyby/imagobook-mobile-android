package it.brancatelli.imagobook.android

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class VideoPlaybackTest {
    @get:Rule val ui = createComposeRule()

    // One second of synthetic SMPTE bars, H.264 High L1.2, 254x212 at 10 fps.
    @Test fun smallAvcVideoDisplaysAFrameAndPlaysToTheEnd() = play("avc-254x212.mp4", false)

    // Same frame size with a 550 Hz AAC test tone.
    @Test fun audioCanBeEnabledAndMutedDuringPlayback() = play("tone.mp4", true)

    private fun play(asset: String, audio: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val clip = File.createTempFile("avc", ".mp4", instrumentation.targetContext.cacheDir)
        lateinit var player: ExoPlayer
        lateinit var view: PlayerView
        var rendered = false
        var ended = false
        var failure: PlaybackException? = null
        instrumentation.context.assets.open(asset).use { input ->
            clip.outputStream().use { output -> input.copyTo(output) }
        }
        try {
            ui.runOnIdle { player = videoPlayer(instrumentation.targetContext) }
            ui.setContent {
                Box(Modifier.fillMaxSize()) {
                    AndroidView(factory = { PlayerView(it).also { v -> view = v } }, modifier = Modifier.fillMaxSize())
                    VideoSound(player, Modifier.align(Alignment.TopEnd).padding(top = 42.dp))
                }
            }
            ui.runOnIdle {
                assertEquals(0f, player.volume, 0f)
                view.player = player
                player.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { rendered = true }
                    override fun onPlaybackStateChanged(state: Int) { ended = state == Player.STATE_ENDED }
                    override fun onPlayerError(error: PlaybackException) { failure = error }
                })
                player.setMediaItem(MediaItem.fromUri(Uri.fromFile(clip)))
                player.prepare()
                player.play()
            }
            try {
                ui.waitUntil(15000) { ui.runOnUiThread { rendered || failure != null } }
                ui.runOnIdle { failure?.let { throw AssertionError("AVC playback failed", it) } }
                val enable = ui.onNodeWithContentDescription("Attiva audio")
                val mute = ui.onNodeWithContentDescription("Disattiva audio")
                if (audio) {
                    enable.assertIsDisplayed().performTouchInput { click() }
                    val start = ui.runOnIdle {
                        assertEquals(1f, player.volume, 0f)
                        assertNotNull(player.audioFormat)
                        player.currentPosition
                    }
                    ui.waitUntil(5000) { ui.runOnUiThread { player.currentPosition >= start + 600 } }
                    mute.assertIsDisplayed().performTouchInput { click() }
                    ui.runOnIdle { assertEquals(0f, player.volume, 0f) }
                    enable.assertIsDisplayed()
                } else {
                    enable.assertDoesNotExist()
                    mute.assertDoesNotExist()
                }
                ui.waitUntil(15000) { ui.runOnUiThread { ended || failure != null } }
                ui.runOnIdle {
                    failure?.let { throw AssertionError("AVC playback failed", it) }
                    assertTrue(rendered)
                    assertTrue(ended)
                }
            } finally {
                ui.runOnIdle { view.player = null; player.release() }
            }
        } finally {
            clip.delete()
        }
    }
}
