package it.brancatelli.imagobook.android

import android.app.Application
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.*
import org.junit.Assert.*

@OptIn(coil3.annotation.DelicateCoilApi::class)
class WarningTest {
    @get:Rule val ui = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val requests = CopyOnWriteArrayList<String>()
    private val photo = Media("image", "https://example.org/full", "https://example.org/preview",
        "image/jpeg", null, null, "Foto protetta")
    private val warned = Post("protected", Author("p", "Esempio", null, null), "Testo protetto", true,
        "Avviso", listOf(photo), false, null)
    private val posts = mutableStateOf((0..10).map {
        if (it == 4) warned else warned.copy(id = "post-$it", content = "Post $it",
            gated = false, attachments = listOf(photo.copy(url = "https://example.org/$it", preview = null, alt = "Foto $it")))
    })

    @Before fun start() {
        val loader = ImageLoader.Builder(app).components {
            add(Interceptor { chain ->
                requests.add(chain.request.data.toString())
                if (chain.request.data.toString().endsWith("/broken"))
                    return@Interceptor ErrorResult(null, chain.request, java.io.IOException("No preview"))
                SuccessResult(ColorImage(0xff6090ab.toInt(), 1000, 800), chain.request, DataSource.MEMORY)
            })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        val model = ImagoModel(app, SessionStore(app, "warning-test"), OpenBook(Transport { error("Unexpected API") }))
        ui.setContent { MaterialTheme { Browse(Screen(starting = false, connected = true, posts = posts.value), model) } }
    }

    @After fun finish() { SingletonImageLoader.reset() }

    private val list = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    private val cover = hasText("Mostra contenuto")
    private fun reveal() {
        ui.onNode(cover).assertIsDisplayed().performTouchInput { click() }
        ui.waitForIdle()
        ui.onNodeWithText("Testo protetto").assertExists()
        ui.onNodeWithContentDescription("Foto protetta").assertIsDisplayed()
        ui.onNode(cover).assertDoesNotExist()
    }

    @Test fun revealAfterScrollingAndCoverAgainWhenOffscreen() {
        ui.onNode(list).performScrollToIndex(3)
        ui.onNode(list).performTouchInput { swipeUp(startY = height * .8f, endY = height * .53f, durationMillis = 850) }
        ui.onNode(cover).assertIsDisplayed()
        ui.onNodeWithText("Testo protetto").assertDoesNotExist()
        if (Build.VERSION.SDK_INT >= 31) ui.waitUntil(5000) { photo.preview in requests }
        assertFalse(photo.url in requests)
        reveal()
        ui.waitUntil(5000) { photo.preview in requests }
        assertFalse(photo.url in requests)
        ui.onNodeWithContentDescription("Nascondi contenuto").performClick()
        reveal()
        ui.onNode(list).performScrollToIndex(8)
        ui.waitForIdle()
        ui.onNode(list).performScrollToIndex(4)
        ui.onNode(cover).assertIsDisplayed()
        ui.onNodeWithText("Testo protetto").assertDoesNotExist()
    }

    @Test fun brokenPreviewCanOnlyFallBackToOriginalAfterReveal() {
        val preview = "https://example.org/broken"
        ui.runOnIdle { posts.value = listOf(warned.copy(attachments = listOf(photo.copy(preview = preview)))) }
        ui.onNode(cover).assertIsDisplayed()
        if (Build.VERSION.SDK_INT >= 31) ui.waitUntil(5000) { preview in requests }
        assertFalse(photo.url in requests)
        ui.onNode(cover).performClick()
        ui.waitUntil(5000) { photo.url in requests }
        ui.onNodeWithContentDescription("Foto protetta").assertIsDisplayed()
    }

    @Test fun remotePhotoCanUseTheOriginalAsPreviewButChangedContentRequiresAnotherTap() {
        val remote = warned.copy(attachments = listOf(photo.copy(preview = photo.url)))
        ui.runOnIdle { posts.value = listOf(remote) }
        ui.onNode(cover).assertIsDisplayed()
        if (Build.VERSION.SDK_INT >= 31) ui.waitUntil(5000) { photo.url in requests }
        ui.onNodeWithContentDescription("Foto protetta").assertDoesNotExist()
        ui.onNodeWithText("Testo protetto").assertDoesNotExist()
        reveal()
        ui.runOnIdle { posts.value = listOf(remote.copy(content = "Testo cambiato")) }
        ui.onNode(cover).assertIsDisplayed()
        ui.onNodeWithText("Testo cambiato").assertDoesNotExist()
        ui.onNodeWithContentDescription("Foto protetta").assertDoesNotExist()
    }

    @Test fun previewAndRevealedPhotoHaveIdenticalBoundsAndKeepNextPostStill() {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 31)
        val caption = "Prima riga\nSeconda riga\n#Foto #Natura"
        val remote = warned.copy(content = caption, attachments = listOf(photo.copy(preview = photo.url)))
        // A retained key at index 1 would anchor the lazy list to the second row
        // and put the first row's hide button behind the floating Home header.
        ui.runOnIdle { posts.value = listOf(remote, posts.value.first().copy(id = "next")) }
        ui.onNode(list).performScrollToIndex(0)
        val next = ui.onNodeWithContentDescription("Foto 0")
        val hidden = ui.onNode(cover)
        val shown = ui.onNodeWithContentDescription("Foto protetta")
        ui.waitUntil(5000) {
            hidden.fetchSemanticsNode().size.let { kotlin.math.abs(it.width * .8f - it.height) < 1f }
        }
        val frame = hidden.fetchSemanticsNode().boundsInRoot
        val top = next.fetchSemanticsNode().boundsInRoot.top
        repeat(2) {
            ui.onNodeWithText(caption).assertDoesNotExist()
            shown.assertDoesNotExist()
            hidden.performTouchInput { click() }
            ui.onNodeWithText(caption).assertIsDisplayed()
            assertEquals(frame, shown.fetchSemanticsNode().boundsInRoot)
            assertEquals(top, next.fetchSemanticsNode().boundsInRoot.top, 0f)
            ui.onNodeWithContentDescription("Nascondi contenuto").assertIsDisplayed().performTouchInput { click() }
            assertEquals(frame, hidden.fetchSemanticsNode().boundsInRoot)
            assertEquals(top, next.fetchSemanticsNode().boundsInRoot.top, 0f)
        }
    }
}
