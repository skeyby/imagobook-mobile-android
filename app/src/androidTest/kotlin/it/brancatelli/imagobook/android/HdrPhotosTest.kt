package it.brancatelli.imagobook.android

import android.app.Application
import android.content.pm.ActivityInfo
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layoutBounds
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.request.ImageRequest
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*

@OptIn(coil3.annotation.DelicateCoilApi::class)
class HdrPhotosTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val requests = CopyOnWriteArrayList<String>()
    private val photo = Media("photo", "https://example.org/ultra.jpg", "https://example.org/pq.avif",
        "image/jpeg", 800, 400, "Foto HDR")
    private val sdr = photo.copy(id = "sdr", url = "https://example.org/sdr.jpg", preview = null, alt = "Foto SDR")
    private val post = Post("p", Author("a", "Alex", null, null), "Testo", false, null,
        listOf(photo), false, null)
    private val posts = mutableStateOf(listOf(post))
    private val supported = mutableStateOf(true)
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private fun bytes(file: String) = assets.open("hdr/$file").use { it.readBytes() }

    @Test fun ambiguousTransformedAndTruncatedAvifUsePlatformDecoder() {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 34)
        val data = bytes("identity.avif")
        val offset = data.toString(Charsets.ISO_8859_1).indexOf("ispe")
        assertTrue(offset > 0)
        assertNotNull(IdentityAvif.identityColor(data))
        for (type in listOf("irot", "imir", "clap")) {
            val variant = data.clone()
            type.toByteArray().copyInto(variant, offset)
            assertNull(type, IdentityAvif.identityColor(variant))
        }
        // Replace the first properties with another valid colr and a padding box.
        val second = data.toString(Charsets.ISO_8859_1).indexOf("colr") - 4
        val first = offset - 4
        val duplicate = data.clone()
        data.copyInto(duplicate, first, second, second + 19)
        java.nio.ByteBuffer.wrap(duplicate).putInt(first + 19, second - first - 19)
        "free".toByteArray().copyInto(duplicate, first + 23)
        assertNull(IdentityAvif.identityColor(duplicate))
        assertNull(IdentityAvif.identityColor(data.copyOf(offset)))
    }

    @Test fun identityMatrixPreservesNeutralAndWarmChannels() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 34)
        val loader = SingletonImageLoader.get(app)
        for ((name, width) in listOf("identity.avif" to 128, "identity.avif" to 64, "identity-hlg.avif" to 64)) {
            val request = ImageRequest.Builder(app).data(bytes(name)).size(width, width).build()
            val image = loader.execute(request).image as coil3.BitmapImage
            assertTrue(image.isHdrPhoto())
            val bitmap = image.bitmap
            val transfer = if ("hlg" in name) android.graphics.ColorSpace.Named.BT2020_HLG
                else android.graphics.ColorSpace.Named.BT2020_PQ
            assertEquals(android.graphics.ColorSpace.get(transfer), bitmap.colorSpace)
            assertEquals(width, bitmap.width)
            val gray = bitmap.getColor(width / 4, width / 4)
            val warm = bitmap.getColor(width * 3 / 4, width / 4)
            for (channel in listOf(gray.red(), gray.green(), gray.blue())) assertEquals(512f / 1023, channel, .005f)
            assertEquals(560f / 1023, warm.red(), .005f)
            assertEquals(512f / 1023, warm.green(), .005f)
            assertEquals(420f / 1023, warm.blue(), .005f)
        }
    }

    @After fun reset() = SingletonImageLoader.reset()

    @Test fun coilRecognizesGainMapsAndHdrTransferFunctionsAfterResizing() = runBlocking {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 34)
        val loader = SingletonImageLoader.get(app)
        val samples = mapOf("ultra.jpg" to true, "sdr.jpg" to false, "hlg.avif" to true,
            "pq.avif" to true, "sdr.avif" to false)
        for ((file, expected) in samples) {
            for (width in listOf(1080, 320)) {
                val request = ImageRequest.Builder(app).data(bytes(file)).size(width, width).build()
                val image = requireNotNull(loader.execute(request).image) { file }
                assertEquals("$file at $width", expected, image.isHdrPhoto())
            }
        }
    }

    private fun setupImages(): ImagoModel {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 34)
        val loader = ImageLoader.Builder(app).components {
            add(Interceptor { chain ->
                val url = chain.request.data.toString()
                requests.add(url)
                chain.withRequest(chain.request.newBuilder().data(bytes(url.substringAfterLast('/'))).build()).proceed()
            })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        return ImagoModel(app, SessionStore(app, "hdr-test"), OpenBook(Transport { error("Unexpected API") }))
    }

    private fun feed(detail: Detail? = null) {
        val model = setupImages()
        ui.setContent {
            // Exercise the real window on SDR emulators by simulating only display capability.
            CompositionLocalProvider(LocalHdrPhotos provides rememberHdrPhotos(supported.value)) {
                val screen = Screen(starting = false, connected = true, posts = posts.value, detail = detail,
                    key = if (detail == null) 0 else 1)
                MaterialTheme { Home(screen, model) {} }
            }
        }
    }

    private fun expectHdr(enabled: Boolean) {
        val mode = if (enabled) ActivityInfo.COLOR_MODE_HDR else ActivityInfo.COLOR_MODE_DEFAULT
        ui.waitUntil(8000) { ui.runOnUiThread { ui.activity.window.colorMode == mode } }
    }

    @Test fun idleVideoUsesOnlyItsHdrPosterAndRestoresWindowOnExit() {
        val model = setupImages()
        val clip = photo.copy(mime = "video/mp4", url = "https://example.org/clip.mp4",
            preview = "https://example.org/hlg.avif")
        val showing = mutableStateOf(true)
        ui.setContent {
            if (showing.value) {
                val photos = requireNotNull(rememberHdrPhotos(supported = true))
                CompositionLocalProvider(LocalHdrPhotos provides photos) {
                    Box(Modifier.fillMaxSize().layoutBounds(photos.viewport)) {
                        // Without an active video owner, the selected page displays its poster.
                        PostRow(post.copy(attachments = listOf(clip)), true, true, model)
                    }
                }
            }
        }
        expectHdr(true)
        assertEquals(setOf(clip.preview), requests.toSet())
        ui.runOnIdle { showing.value = false }
        expectHdr(false)
    }

    @Test fun onlyRevealedSelectedOriginalControlsHdr() {
        posts.value = listOf(post.copy(gated = true, warning = "Avviso", attachments = listOf(photo, sdr)))
        feed()
        ui.waitUntil(5000) { photo.preview in requests }
        expectHdr(false)
        ui.onNodeWithText("Mostra contenuto").performClick()
        expectHdr(true)
        ui.onNodeWithContentDescription("Foto successiva").performClick()
        ui.onNodeWithContentDescription("Foto SDR").assertIsDisplayed()
        expectHdr(false)
        ui.onNodeWithContentDescription("Foto precedente").performClick()
        expectHdr(true)
        ui.onNodeWithContentDescription("Nascondi contenuto").performClick()
        expectHdr(false)
        assertTrue(photo.url in requests)
    }

    @Test fun visibleImagesShareWindowAndRestoreItAfterScrollingOrDisplayChange() {
        val jpeg = post.copy(id = "second", attachments = listOf(photo.copy(preview = null)))
        val rest = (1..10).map { post.copy(id = "row-$it", attachments = listOf(sdr)) }
        posts.value = listOf(post.copy(attachments = listOf(photo.copy(url = photo.preview!!))), jpeg) + rest
        feed()
        ui.waitUntil(8000) { photo.url in requests && photo.preview in requests }
        expectHdr(true)
        ui.runOnIdle { posts.value = listOf(post.copy(attachments = listOf(sdr)), jpeg) + rest }
        ui.waitForIdle()
        expectHdr(true)
        val list = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        list.performScrollToIndex(6)
        expectHdr(false)
        list.performScrollToIndex(0)
        expectHdr(true)
        ui.runOnIdle { supported.value = false }
        expectHdr(false)
        ui.runOnIdle { supported.value = true }
        expectHdr(true)
        ui.runOnIdle { posts.value = emptyList() }
        expectHdr(false)
    }

    @Test fun originalInLongCommentOnlyEnablesHdrWhileImageIsOnScreen() {
        val parent = post.copy(attachments = emptyList())
        val reply = Comment("c", null, parent.author, "Riga\n".repeat(90), listOf(photo))
        feed(Detail(parent, "", post = parent, discussion = Discussion(comments = listOf(reply), finished = true)))
        ui.waitUntil(8000) { photo.url in requests }
        val image = ui.onNodeWithContentDescription("Foto HDR")
        image.assertIsNotDisplayed()
        expectHdr(false)
        // Scroll the thread to the footer, not the horizontal pager inside the comment.
        val list = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        list.performScrollToIndex(3)
        image.assertIsDisplayed()
        expectHdr(true)
        ui.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        expectHdr(false)
        ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        expectHdr(true)
        list.performScrollToIndex(0)
        expectHdr(false)
        assertFalse(photo.preview in requests)
    }
}
