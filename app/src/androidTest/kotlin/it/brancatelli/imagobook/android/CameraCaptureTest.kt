package it.brancatelli.imagobook.android

import android.Manifest
import android.app.Application
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.*
import org.junit.Assert.*

class CameraCaptureTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val scope = MainScope()
    private val model = PostComposer(app, scope, Dispatchers.IO, OpenBook(Transport {
        check(it.method == "GET" && it.url.encodedPath == "/rest/v1/instance")
        Reply(200, """{"instanceUploadLimits":{"maxAttachmentsPerPost":3,"maxAttachmentBytes":50000000,
            "maxVideoAttachmentBytes":50000000,"maxRequestBytes":100000000}}""")
    }), { Session(origin("example.org"), "client", "sample", null, Long.MAX_VALUE) }, { true }, { fail() }, { fail() })

    @After fun finish() {
        ui.runOnUiThread { model.reset() }
        scope.cancel()
    }

    @Test fun previousCaptureCannotCompleteANewDraft() {
        ui.runOnUiThread {
            model.open()
            val old = model.beginCapture(false)
            model.reset()
            assertFalse(old.exists())
            model.open()
            val current = model.beginCapture(true)
            model.finishCapture(old, true)
            model.close()
            assertEquals(DraftWork.CAPTURE, model.state?.busy)
            assertTrue(current.exists())
            model.finishCapture(current, false)
            assertFalse(current.exists())
            assertNull(model.state?.busy)
            assertNull(model.state?.draft)
            assertEquals(UploadIssue.CAMERA, model.state?.issue)
        }
    }

    // Only opt in on an isolated AVD with a synthetic camera and no host audio input.
    private fun openCamera(video: Boolean) {
        Assume.assumeTrue(Build.HARDWARE == "ranchu" &&
            InstrumentationRegistry.getArguments().getString("syntheticCamera") == "true")
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.grantRuntimePermission(app.packageName, Manifest.permission.CAMERA)
        if (video) automation.grantRuntimePermission(app.packageName, Manifest.permission.RECORD_AUDIO)
        ui.runOnUiThread { model.open() }
        ui.setContent { MaterialTheme { model.state?.let { ComposePost(it, model) } } }
        ui.onNodeWithContentDescription("Scegli dalla libreria").assertIsEnabled()
        waitForButton("Scatta foto")
    }

    private fun waitForButton(label: String) {
        ui.waitUntil(20000) {
            ui.onAllNodesWithContentDescription(label).fetchSemanticsNodes()
                .any { !it.config.contains(SemanticsProperties.Disabled) }
        }
    }

    private fun draft(): DraftFile {
        // The camera callback can finish before Compose displays the draft toolbar.
        waitForButton("Pubblica")
        assertNull(model.state!!.issue)
        ui.onNodeWithContentDescription("Pubblica").assertIsEnabled()
        return model.state!!.draft!!.media
    }

    @Test fun zoomResetAndShutterCreateAJpegDraft() {
        openCamera(false)
        val reset = ui.onNodeWithContentDescription("Ripristina zoom")
        fun ratio() = reset.fetchSemanticsNode().config[SemanticsProperties.StateDescription]
        val initial = ratio()
        ui.onNodeWithContentDescription("Aumenta zoom").performClick()
        ui.waitUntil(5000) { ratio() != initial }
        reset.performClick()
        ui.waitUntil(5000) { ratio() == initial }
        ui.onNodeWithContentDescription("Scatta foto").performClick()
        val photo = draft()
        assertEquals("image/jpeg", photo.mime)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(photo.file.path, bounds)
        assertTrue(bounds.outWidth > 0 && bounds.outHeight > 0)
        ui.onNodeWithContentDescription("Annulla").performClick()
        ui.onNodeWithText("Elimina e scegli di nuovo").performClick()
        waitForButton("Scatta foto")
        ui.onNodeWithContentDescription("Scegli dalla libreria").assertIsDisplayed()
        assertFalse(photo.file.exists())
    }

    @Test fun cameraCanAppendAnotherPhotoAndBackKeepsBoth() {
        openCamera(false)
        ui.onNodeWithContentDescription("Scatta foto").performClick()
        val first = draft()
        ui.onNodeWithText("Aggiungi foto o video").performScrollTo().performClick()
        ui.onNodeWithText("Fotocamera").performClick()
        waitForButton("Scatta foto")
        ui.onNodeWithContentDescription("Scatta foto").performClick()
        val second = draft()
        assertNotEquals(first.file, second.file)
        assertEquals(listOf(first, second), model.state!!.draft!!.items.map { it.media })
        ui.onNodeWithContentDescription("Aggiungi foto o video").performScrollTo().performClick()
        ui.onNodeWithText("Fotocamera").performClick()
        waitForButton("Scatta foto")
        ui.onNodeWithContentDescription("Indietro").performClick()
        ui.onNodeWithContentDescription("Allegato 2 di 2").assertExists()
        assertTrue(first.file.exists() && second.file.exists())
    }

    private fun recordVideo() {
        openCamera(true)
        ui.onNodeWithText("Video").performClick()
        waitForButton("Registra video")
        ui.onNodeWithContentDescription("Registra video").performClick()
        waitForButton("Termina registrazione")
        ui.onNodeWithContentDescription("Scegli dalla libreria").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Chiudi").assertIsNotEnabled()
        ui.onNodeWithText("Foto").assertIsNotEnabled()
        val end = SystemClock.elapsedRealtime() + 1200
        ui.waitUntil(5000) { SystemClock.elapsedRealtime() >= end }
    }

    @Test fun leavingCameraStopsRecordingAndKeepsDraft() {
        recordVideo()
        val scenario = ui.activityRule.scenario
        scenario.moveToState(Lifecycle.State.STARTED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        assertTrue(draft().video)
    }

    @Test fun videoStopsInEditorWithAudioAndVideoTracks() {
        recordVideo()
        ui.onNodeWithContentDescription("Termina registrazione").performClick()
        val video = draft()
        assertEquals("video/mp4", video.mime)
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(video.file.path)
            assertEquals("yes", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
            assertEquals("yes", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
        } finally { reader.release() }
    }
}
