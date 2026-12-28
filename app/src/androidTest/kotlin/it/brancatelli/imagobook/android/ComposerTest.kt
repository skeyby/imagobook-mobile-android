package it.brancatelli.imagobook.android

import android.app.Application
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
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
    private var onRequest: ((okhttp3.Request) -> Unit)? = null
    private var selection = listOf("tone.mp4", "bars.heic")
    private val picker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                                         input: I, options: ActivityOptionsCompat?) {
                check(contract is PickMultipleVisualMedia)
                dispatchResult(requestCode, selection.map { Uri.parse("content://example.org/$it") })
            }
        }
    }
    private val limits = """{"instanceUploadLimits":{"maxAttachmentsPerPost":4,"maxAttachmentBytes":500000,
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
            onRequest?.invoke(it)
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
        model = PostComposer(app, scope, Dispatchers.IO, api, { creds }, { true }, { fail() }, { refreshes.incrementAndGet() },
            importFile = { uri -> asset(requireNotNull(uri.lastPathSegment)).use { app.copyMedia(it) } })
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
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                MaterialTheme {
                    model.state?.takeUnless { it == ComposeState() }?.let { ComposePost(it, model) }
                }
            }
        }
        ui.onNodeWithContentDescription("Pubblica").assertIsEnabled()
    }

    private fun addBatch() {
        ui.onNodeWithText("Aggiungi foto o video").performScrollTo().performClick()
        ui.onNodeWithText("Scegli dalla libreria").performClick()
        ui.waitUntil(10000) { model.state?.busy == null }
    }

    @Test fun carouselHasIndependentAltSharedWarningAndConfirmedRemoval() {
        start(false) { Reply(201, "") }
        ui.onNodeWithContentDescription("Testo alternativo").performTextReplacement("Primo")
        ui.onNodeWithContentDescription("Didascalia").performTextReplacement("Una giornata a Helsinki")
        Espresso.closeSoftKeyboard()
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(500)
        snapshot("phase7-editor")
        addBatch()
        val files = model.state!!.draft!!.items.map { it.media.file }
        assertEquals(3, files.size)
        assertTrue(model.state!!.draft!!.media.video)
        ui.onNodeWithContentDescription("Testo alternativo").performScrollTo().performTextReplacement("Video")
        Espresso.closeSoftKeyboard()
        ui.onNodeWithContentDescription("Organizza allegati").performScrollTo().performClick()
        ui.onNodeWithText("Sposta a destra").performClick()
        ui.onNodeWithContentDescription("Allegato 3 di 3").assertExists()
        assertEquals("Video", model.state!!.draft!!.selected.alt)
        ui.onNodeWithContentDescription("Allegato precedente").performClick()
        ui.onNodeWithContentDescription("Allegato precedente").performClick()
        ui.onNodeWithText("Primo").assertExists()
        ui.onNodeWithContentDescription("Foto").performScrollTo().performTouchInput { swipeLeft() }
        ui.waitUntil(5000) { model.state!!.draft!!.index == 1 }
        ui.onNodeWithContentDescription("Allegato precedente").performClick()
        ui.onNodeWithText("Primo").assertExists()
        ui.onNodeWithText("Contenuto sensibile").performScrollTo().performClick()
        val reason = ui.onNodeWithContentDescription("Motivo (facoltativo)")
        reason.performScrollTo().performTextReplacement("x".repeat(256))
        ui.onNodeWithContentDescription("Pubblica").assertIsNotEnabled()
        reason.performTextReplacement("Spoiler")
        Espresso.closeSoftKeyboard()
        ui.onNodeWithContentDescription("Pubblica").assertIsEnabled()
        ui.waitForIdle()
        snapshot("phase7-warning")
        ui.onNodeWithContentDescription("Organizza allegati").performScrollTo().performClick()
        ui.waitForIdle()
        snapshot("phase7-menu")
        ui.onNodeWithText("Rimuovi").performClick()
        assertTrue(files.first().exists())
        ui.onNodeWithText("Rimuovi").performClick()
        assertFalse(files.first().exists())
        assertEquals(2, model.state!!.draft!!.items.size)
        assertEquals("Spoiler", model.state!!.draft!!.reason)
        ui.onNodeWithContentDescription("Pubblica").performClick()
        ui.waitUntil(5000) { model.state == null }
        assertTrue(files.none { it.exists() })
        assertEquals(1, writes.get())
    }

    @Test fun progressWaitsForServerConfirmationAndNeverReplaysThePost() {
        val gate = java.util.concurrent.CountDownLatch(1)
        onRequest = { request ->
            if (request.method == "POST") {
                val body = request.body!!
                val buffer = okio.Buffer()
                body.writeTo(buffer)
                assertEquals(body.contentLength(), buffer.size)
            }
        }
        start(false) {
            gate.await(10, java.util.concurrent.TimeUnit.SECONDS)
            Reply(201, "")
        }
        try {
            ui.onNodeWithContentDescription("Pubblica").performClick()
            ui.waitUntil(5000) { model.state?.progress?.fraction == 1f }
            ui.onNodeWithText("In attesa di conferma…").assertIsDisplayed()
            ui.onNodeWithContentDescription("Pubblica").assertIsNotEnabled()
            assertNull(model.state!!.result)
            snapshot("phase7-progress")
        } finally { gate.countDown() }
        ui.waitUntil(5000) { model.state == null }
        assertEquals(1, writes.get())
    }

    @Test fun cancellingPreflightDoesNotSendOrLoseTheDraft() {
        val started = java.util.concurrent.CountDownLatch(1)
        val gate = java.util.concurrent.CountDownLatch(1)
        start(false) { error("Unexpected POST") }
        val original = model.state!!.draft!!
        onRequest = { request ->
            if (request.method == "GET") {
                started.countDown()
                gate.await(10, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
        try {
            ui.runOnIdle { model.submit() }
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            ui.runOnIdle { model.stop() }
            assertTrue(model.state!!.canPublish)
            assertEquals(original, model.state!!.draft)
        } finally { gate.countDown() }
        assertEquals(0, writes.get())
    }

    @Test fun failedImportDoesNotPartiallyAppendOrDiscardDraft() {
        start(false) { error("Unexpected POST") }
        val original = model.state!!.draft!!
        val before = app.draftFolder().listFiles()!!.toSet()
        selection = listOf("bars.heic", "missing")
        addBatch()
        assertEquals(UploadIssue.IMPORT, model.state!!.issue)
        assertEquals(original, model.state!!.draft)
        assertEquals(before, app.draftFolder().listFiles()!!.toSet())
    }

    @Test fun stopAfterDispatchPreservesFilesAndRequiresAnExplicitDecision() {
        val gate = java.util.concurrent.CountDownLatch(1)
        start(false) {
            gate.await(10, java.util.concurrent.TimeUnit.SECONDS)
            throw IOException()
        }
        try {
            ui.onNodeWithContentDescription("Pubblica").performClick()
            ui.waitUntil(5000) { writes.get() == 1 }
            ui.onNodeWithText("Interrompi invio").performClick()
            ui.onNode(hasText("Interrompi invio") and hasAnyAncestor(isDialog())).performClick()
            assertTrue(model.state!!.draft!!.media.file.exists())
        } finally { gate.countDown() }
        ui.waitUntil(5000) { model.state?.result == Publication.Uncertain }
        ui.runOnIdle { model.submit() }
        assertEquals(1, writes.get())
        ui.onNodeWithText("Valuta un nuovo invio").performClick()
        ui.onNodeWithText("Possibile duplicato").assertIsDisplayed()
        ui.onNodeWithText("Abilita un nuovo invio").performClick()
        assertTrue(model.state!!.draft!!.media.file.exists())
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
        ui.onNodeWithText("Valuta un nuovo invio").performClick()
        ui.onNodeWithText("Possibile duplicato").assertIsDisplayed()
        ui.onNodeWithText("Abilita un nuovo invio").performClick()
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
