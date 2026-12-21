package it.brancatelli.imagobook.android

import android.app.Application
import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FullscreenTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val frames = AtomicInteger()
    private val players = mutableListOf<ExoPlayer>()
    private val controls = ui.onNodeWithContentDescription("Nascondi controlli video")
    private val video = ui.onNodeWithContentDescription("Video protetto")
    private val clip = Media("m", "https://example.org/clip.mp4", null, "video/mp4", 254, 212, "Video protetto")
    private val post = Post("p", Author("a", "Alex", null, null), "Didascalia", true, "Avviso",
        listOf(clip, clip.copy(id = "next", alt = "Secondo video")), false, null)

    private fun openFeed(file: File) {
        val model = ImagoModel(app, SessionStore(app, "video-test"), OpenBook(Transport { error("Unexpected API") }))
        val screen = Screen(starting = false, connected = true, posts = listOf(post))
        ui.runOnUiThread {
            ui.activity.setContent {
                CompositionLocalProvider(LocalFeedPlayer provides { context, url ->
                    assertEquals(clip.url, url)
                    videoPlayer(context).apply {
                        players.add(this)
                        addListener(object : Player.Listener {
                            override fun onRenderedFirstFrame() { frames.incrementAndGet() }
                        })
                        setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                    }
                }) { MaterialTheme { Browse(screen, model) } }
            }
        }
        ui.onNodeWithText("Mostra contenuto").assertIsDisplayed()
        ui.runOnIdle { assertTrue(players.isEmpty()) }
        ui.onNodeWithText("Mostra contenuto").performClick()
        ui.waitUntil(10000) { frames.get() > 0 }
    }

    private fun showControls() {
        video.assertIsDisplayed().performTouchInput { click() }
        ui.waitUntil(3000) { controls.isDisplayed() }
    }

    private fun expandOrCollapse() {
        val before = frames.get()
        Espresso.onView(withId(androidx.media3.ui.R.id.exo_fullscreen)).perform(click())
        ui.waitUntil(5000) { frames.get() > before }
    }

    @Test fun fullscreenKeepsPlaybackAndConsentUntilExplicitCover() {
        val file = File.createTempFile("fullscreen", ".mp4", app.cacheDir)
        try {
            InstrumentationRegistry.getInstrumentation().context.assets.open("tone.mp4").use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
            openFeed(file)
            ui.runOnIdle {
                players.single().apply {
                    pause()
                    seekTo(700)
                }
            }
            ui.waitUntil(5000) { ui.runOnUiThread { players.single().playbackState == Player.STATE_READY } }
            showControls()
            controls.assertIsDisplayed().performClick()
            ui.onNodeWithText("Alex").assertIsDisplayed()
            showControls()
            ui.onNodeWithContentDescription("Attiva audio").performClick()
            expandOrCollapse()
            ui.onNode(isDialog()).assertExists()
            ui.onNodeWithContentDescription("Disattiva audio").assertIsDisplayed()
            expandOrCollapse()
            ui.onNode(isDialog()).assertDoesNotExist()
            video.assertIsDisplayed()
            ui.onNodeWithText("1 / 2").assertIsDisplayed()
            ui.runOnIdle {
                val player = players.single()
                assertFalse(player.playWhenReady)
                assertEquals(700L, player.currentPosition)
                assertEquals(1f, player.volume, 0f)
            }
            showControls()
            expandOrCollapse()
            controls.assertIsDisplayed().performClick()
            controls.assertDoesNotExist()
            Espresso.pressBack()
            ui.onNode(isDialog()).assertDoesNotExist()
            showControls()
            expandOrCollapse()
            ui.onNodeWithContentDescription("Nascondi contenuto").performClick()
            ui.onNode(isDialog()).assertDoesNotExist()
            ui.onNodeWithText("Mostra contenuto").assertIsDisplayed()
            ui.onNodeWithText("Didascalia").assertDoesNotExist()
            ui.runOnIdle { assertTrue(players.single().isReleased) }
        } finally { file.delete() }
    }
}
