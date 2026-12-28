package it.brancatelli.imagobook.android

import android.app.Application
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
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
import org.junit.After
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

    private val file by lazy { File.createTempFile("fullscreen", ".mp4", app.cacheDir) }

    @After fun cleanup() { file.delete() }

    private val feed = mutableStateOf<List<Post>>(emptyList())

    private fun openFeed(posts: List<Post>, detail: Detail? = null) {
        feed.value = posts
        InstrumentationRegistry.getInstrumentation().context.assets.open("tone.mp4").use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val model = ImagoModel(app, SessionStore(app, "video-test"), OpenBook(Transport { error("Unexpected API") }))
        val screen = Screen(starting = false, connected = true, detail = detail, key = if (detail == null) 0 else 1)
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
                }) { MaterialTheme { Browse(screen.copy(posts = feed.value), model) } }
            }
        }
    }

    @Test fun commentVideoWaitsForItsFrameAndKeepsPlaybackAcrossFullscreen() {
        val parent = post.copy(gated = false, warning = null, attachments = emptyList())
        val reply = Comment("c", null, parent.author, "Testo della risposta.\n".repeat(55),
            listOf(clip, Media("photo", "invalid", null, "image/jpeg", null, null, "Foto")))
        openFeed(emptyList(), Detail(parent, "", post = parent,
            discussion = Discussion(comments = listOf(reply), finished = true)))
        video.assertIsNotDisplayed()
        ui.runOnIdle { assertTrue(players.isEmpty()) }
        // The nearest scrollable ancestor of the video is the horizontal pager.
        val list = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        val height = list.fetchSemanticsNode().boundsInRoot.height
        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, height * 3) }
        video.assertIsDisplayed()
        ui.waitUntil(10000) { frames.get() > 0 }
        video.assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CustomActions))
        ui.onNodeWithContentDescription("Allegato 1 di 2").assertIsDisplayed()
        ui.runOnIdle { assertEquals(0f, players.single().volume, 0f) }
        showControls()
        ui.onNodeWithContentDescription("Allegato successivo").assertDoesNotExist()
        expandOrCollapse()
        ui.onNode(isDialog()).assertExists()
        leaveFullscreenWithBack()
        ui.runOnIdle { assertFalse(players.single().isReleased) }
        ui.onNodeWithContentDescription("Allegato successivo").performClick()
        ui.waitUntil(5000) { ui.runOnUiThread { players.single().isReleased } }
        ui.onNodeWithContentDescription("Allegato 2 di 2").assertExists()
        ui.onNodeWithText("Riprova").assertExists()
    }

    @Test fun scrollingKeepsThePlayingVideoUntilAnotherIsTapped() {
        val posts = (0..4).map {
            post.copy(id = "post-$it", gated = false, warning = null,
                attachments = listOf(clip.copy(alt = "Video $it")))
        }
        // Establish the initial owner before another clip can also qualify for autoplay.
        openFeed(posts.take(1))
        ui.waitUntil(10000) { frames.get() > 0 }
        ui.runOnIdle { feed.value = posts }
        val first = ui.onNodeWithContentDescription("Video 0")
        val second = ui.onNodeWithContentDescription("Video 1")
        val bounds = first.fetchSemanticsNode().boundsInRoot
        val owner = ui.runOnIdle { players.single() }
        val list = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy) and
            SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, bounds.top + bounds.height * .65f) }
        ui.waitForIdle()
        first.assertIsDisplayed()
        second.assertIsDisplayed()
        ui.runOnIdle { assertFalse(owner.isReleased); assertEquals(1, players.size) }
        second.performTouchInput { click() }
        ui.waitUntil(5000) { controls.isDisplayed() }
        ui.runOnIdle {
            assertTrue(owner.isReleased)
            assertEquals(2, players.size)
            assertEquals(0f, players.last().volume, 0f)
        }
        list.performScrollToIndex(4)
        ui.waitUntil(5000) { ui.runOnUiThread { players[1].isReleased } }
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

    private fun leaveFullscreenWithBack() {
        // Espresso.pressBack can pick the unfocused activity underneath the fullscreen dialog.
        ui.onNode(isDialog()).assertExists()
        ui.waitUntil(5000) { ui.runOnUiThread { !ui.activity.hasWindowFocus() } }
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        // Back dispatch can finish before the dialog window is removed.
        ui.waitUntil(5000) { ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun leavingTheAppPausesFullscreenAndReturnsMuted() {
        openFeed(listOf(post.copy(gated = false, warning = null)))
        ui.waitUntil(10000) { frames.get() > 0 }
        showControls()
        expandOrCollapse()
        ui.onNodeWithContentDescription("Attiva audio").performClick()
        val player = ui.runOnIdle {
            players.single().also {
                it.repeatMode = Player.REPEAT_MODE_ONE
                it.seekTo(0)
                it.play()
            }
        }
        ui.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        ui.runOnUiThread {
            assertFalse(player.playWhenReady)
            assertEquals(0f, player.volume, 0f)
        }
        ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        ui.onNode(isDialog()).assertExists()
        ui.runOnIdle {
            assertSame(player, players.single())
            assertTrue(player.playWhenReady)
            assertEquals(0f, player.volume, 0f)
        }
    }

    @Test fun fullscreenKeepsPlaybackAndConsentUntilExplicitCover() {
        openFeed(listOf(post))
        ui.onNodeWithText("Mostra contenuto").assertIsDisplayed()
        ui.runOnIdle { assertTrue(players.isEmpty()) }
        ui.onNodeWithText("Mostra contenuto").performClick()
        ui.waitUntil(10000) { frames.get() > 0 }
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
        ui.onNodeWithContentDescription("Allegato 1 di 2").assertIsDisplayed()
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
        leaveFullscreenWithBack()
        showControls()
        expandOrCollapse()
        ui.onNodeWithContentDescription("Nascondi contenuto").performClick()
        ui.onNode(isDialog()).assertDoesNotExist()
        ui.onNodeWithText("Mostra contenuto").assertIsDisplayed()
        ui.onNodeWithText("Didascalia").assertDoesNotExist()
        ui.runOnIdle { assertTrue(players.single().isReleased) }
    }
}
