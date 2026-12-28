package it.brancatelli.imagobook.android

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*

class ComposerTest {
    @get:Rule val ui = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scope = MainScope()
    private val writes = AtomicInteger()
    private val checks = AtomicInteger()
    private val refreshes = AtomicInteger()
    private val id = "5146b1f5-0e95-4be9-a194-25cb5d1d8081"
    private val limits = """{"instanceUploadLimits":{"maxAttachmentsPerPost":1,"maxAttachmentBytes":500000,
        "maxVideoAttachmentBytes":500000,"maxRequestBytes":600000}}"""
    private val creds = Session(origin("https://example.org"), "client", "sample", null, Long.MAX_VALUE)
    private lateinit var model: PostComposer

    private fun asset(name: String) = InstrumentationRegistry.getInstrumentation().context.assets.open(name)

    @After fun finish() {
        scope.cancel()
        if (::model.isInitialized) model.reset()
    }

    private fun start(video: Boolean, portrait: Boolean = false, send: () -> Reply) {
        val api = OpenBook(Transport {
            when (it.url.encodedPath) {
                "/rest/v1/instance" -> Reply(200, limits)
                POSTS -> { writes.incrementAndGet(); send() }
                PUBLICATIONS + id -> {
                    assertEquals("GET", it.method)
                    checks.incrementAndGet()
                    Reply(200, """{"postPublicationId":"$id","postPublicationStatus":"published","postId":null}""")
                }
                else -> error("Unexpected API call")
            }
        })
        model = PostComposer(app, scope, Dispatchers.IO, api, { creds }, { true }, { fail() }, { refreshes.incrementAndGet() })
        val file = ui.runOnUiThread {
            model.open()
            model.beginCapture(video)
        }
        file.outputStream().use { output ->
            if (portrait) {
                val bitmap = Bitmap.createBitmap(100, 500, Bitmap.Config.ARGB_8888)
                try { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output)) }
                finally { bitmap.recycle() }
            } else asset(if (video) "tone.mp4" else "bars.heic").use { it.copyTo(output) }
        }
        ui.runOnUiThread { model.finishCapture(file, true) }
        ui.waitUntil(10000) { model.state?.busy == null }
        assertNull(model.state?.issue)
        // Keep editor tests independent of the system permission dialog on returning to the camera.
        ui.setContent {
            MaterialTheme {
                model.state?.takeUnless { it == ComposeState() }?.let { ComposePost(it, model) }
            }
        }
        ui.onNodeWithContentDescription("Pubblica").assertIsEnabled()
    }

    @Test fun importedHeicProducesAJpegCopyAndPreservesTheOriginal() {
        val source = app.draftTemp(".heic")
        try {
            val original = asset("bars.heic").use { it.readBytes() }
            source.writeBytes(original)
            val media = source.inputStream().use { app.copyMedia(it) }
            try {
                assertNotEquals(source, media.file)
                assertEquals("image/jpeg", media.mime)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(media.file.path, options)
                assertEquals("image/jpeg", options.outMimeType)
                assertEquals(160, options.outWidth)
                assertEquals(96, options.outHeight)
                assertArrayEquals(original, source.readBytes())
            } finally { media.file.delete() }
        } finally { source.delete() }
    }

    @Test fun photoKeepsItsAspectAndAltLimitControlsTheSendButton() {
        start(false) { error("Unexpected publication") }
        val photo = ui.onNodeWithContentDescription("Foto")
        ui.waitUntil(5000) {
            photo.fetchSemanticsNode().size.let { it.width > 0 && kotlin.math.abs(it.width * .6f - it.height) < 1f }
        }
        val publish = ui.onNodeWithContentDescription("Pubblica")
        val cancel = ui.onNodeWithContentDescription("Annulla")
        assertEquals(cancel.fetchSemanticsNode().positionInRoot.y, publish.fetchSemanticsNode().positionInRoot.y, 0f)
        val alt = ui.onNodeWithContentDescription("Testo alternativo")
        alt.performScrollTo().performTextReplacement("a".repeat(1001))
        publish.assertIsNotEnabled()
        ui.onNodeWithText(app.getString(R.string.alt_limit)).assertExists()
        alt.performTextReplacement("Foto di prova")
        publish.assertIsEnabled()
        ui.onNodeWithText(app.getString(R.string.alt_limit)).assertDoesNotExist()
        assertEquals(0, writes.get())
    }

    @Test fun lostResponsePreservesDraftAndRequiresExplicitDecisionWithoutResending() {
        start(false) { throw IOException() }
        val file = model.state!!.draft!!.media.file
        ui.onNodeWithContentDescription("Didascalia").performTextInput("Prova")
        ui.onNodeWithText("Tutti").performScrollTo().performClick()
        ui.onNodeWithText("Tutti (fuori da Mondo)").assertIsDisplayed()
        snapshot("audience")
        ui.onNodeWithText("Solo follower").performClick()
        ui.onNodeWithContentDescription("Pubblica").performClick()
        ui.waitUntil(5000) { model.state?.result == Publication.Uncertain }
        ui.runOnIdle { model.submit() }
        ui.onNodeWithContentDescription("Pubblica").assertDoesNotExist()
        ui.onNodeWithText("Torna alla bozza").performClick()
        ui.onNodeWithText("Prova").assertExists()
        ui.onNodeWithText("Solo follower").assertExists()
        assertNull(model.state!!.draft!!.location)
        ui.onNodeWithContentDescription("Annulla").performClick()
        ui.onNodeWithText("Continua a modificare").performClick()
        ui.onNode(isDialog()).assertDoesNotExist()
        assertTrue(file.exists())
        ui.onNodeWithContentDescription("Annulla").performClick()
        ui.onNodeWithText("Elimina e chiudi").assertIsDisplayed().performClick()
        ui.onNode(isDialog()).assertDoesNotExist()
        assertNull(model.state)
        assertFalse(file.exists())
        assertEquals(1, writes.get())
    }

    @Test fun tallPhotoLeavesRoomForCaptionAndCanBeReplacedAfterConfirmation() {
        start(false, portrait = true) { error("Unexpected publication") }
        val file = model.state!!.draft!!.media.file
        val photo = ui.onNodeWithContentDescription("Foto")
        val height = ui.onRoot().fetchSemanticsNode().size.height
        ui.waitUntil(5000) { photo.fetchSemanticsNode().size.height > height / 2 }
        assertTrue(photo.fetchSemanticsNode().size.height <= height * .75f + 1)
        ui.onNodeWithContentDescription("Didascalia").assertIsDisplayed()
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        assertEquals(500, options.outHeight)
        ui.onNodeWithContentDescription("Annulla").performClick()
        assertTrue(file.exists())
        ui.onNodeWithText("Elimina e scegli di nuovo").performClick()
        ui.runOnIdle { assertEquals(ComposeState(), model.state) }
        assertFalse(file.exists())
        assertEquals(0, writes.get())
    }

    @Test fun backFromFullscreenReturnsToTheSameVideoDraft() {
        start(true) { error("Unexpected publication") }
        val file = model.state!!.draft!!.media.file
        ui.runOnIdle { model.edit { copy(caption = "Prova") } }
        ui.waitUntil(10000) { ui.onNodeWithContentDescription("Attiva audio").isDisplayed() }
        Espresso.onView(withId(androidx.media3.ui.R.id.exo_fullscreen)).perform(click())
        ui.onNode(isDialog()).assertExists()
        Espresso.pressBack()
        ui.onNode(isDialog()).assertDoesNotExist()
        ui.onNodeWithText("Prova").assertExists()
        ui.onNodeWithContentDescription("Pubblica").assertIsEnabled()
        assertTrue(file.exists())
        assertEquals(0, writes.get())
    }

    @Test fun receiptCanOnlyCheckStatusAndConfirmedPostClosesWithoutDiscardPrompt() {
        start(true) { Reply(202, """{"postPublicationId":"$id","postPublicationStatus":"pending","postId":null}""") }
        val file = model.state!!.draft!!.media.file
        ui.runOnIdle { model.submit(); model.submit() }
        ui.waitUntil(5000) { model.state?.result is Publication.Accepted }
        ui.onNodeWithText("Video in elaborazione").assertExists()
        ui.onNodeWithText("Verifica pubblicazione").performClick()
        ui.waitUntil(5000) { model.state == null }
        assertEquals(1, refreshes.get())
        assertFalse(file.exists())
        assertEquals(1, writes.get())
        assertEquals(1, checks.get())
    }

    @Test fun publishedPhotoNeedsNoResubmissionEvenWithAnUnreadableResponseBody() {
        start(false) { Reply(201, "broken") }
        ui.onNodeWithContentDescription("Pubblica").performClick()
        ui.waitUntil(5000) { model.state == null }
        ui.runOnIdle { model.submit(); model.checkStatus() }
        assertEquals(1, refreshes.get())
        assertEquals(1, writes.get())
        assertEquals(0, checks.get())
    }

    @Test fun failedLocationIsOptionalAndClosingAnAcceptedReceiptStopsPolling() {
        start(false) { Reply(202, """{"postPublicationId":"$id","postPublicationStatus":"pending","postId":null}""") }
        ui.runOnIdle { model.locate(false) }
        assertNull(model.state!!.draft!!.location)
        ui.onNodeWithText(app.getString(R.string.location_denied)).assertExists()
        ui.onNodeWithContentDescription("Pubblica").assertIsEnabled().performClick()
        ui.waitUntil(5000) { model.state?.result is Publication.Accepted }
        ui.onNodeWithText("Chiudi").performClick()
        ui.mainClock.advanceTimeBy(6000)
        assertNull(model.state)
        assertEquals(0, checks.get())
        assertEquals(0, refreshes.get())
    }
}
