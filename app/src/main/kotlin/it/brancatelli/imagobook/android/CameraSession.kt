package it.brancatelli.imagobook.android

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.PointF
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ZoomState
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.video.AudioConfig
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.io.File

// One session per viewfinder. CameraX delivers capture callbacks on the main thread.
internal class CameraSession(
    private val context: Context,
    private val owner: LifecycleOwner,
    private val model: PostComposer
) {
    val preview = PreviewView(context).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FIT_CENTER
    }
    private var controller: LifecycleCameraController? = null
    private var recording: Recording? = null
    private var output: File? = null
    private var disposed = false
    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        // Stop as soon as the user leaves, even on a quick Home and back.
        if (event == Lifecycle.Event.ON_PAUSE) stop()
    }

    var video by mutableStateOf(false)
        private set
    var recordingStarted by mutableStateOf(false)
        private set
    var streaming by mutableStateOf(false)
        private set
    var zoom by mutableStateOf<ZoomState?>(null)
        private set
    class Focus(val point: PointF)
    var focus by mutableStateOf<Focus?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    var message by mutableStateOf<Int?>(null)

    fun start() {
        owner.lifecycle.addObserver(lifecycleObserver)
        preview.previewStreamState.observe(owner) {
            streaming = it == PreviewView.StreamState.STREAMING
            if (streaming) failed = false
        }
        try {
            val camera = LifecycleCameraController(context)
            controller = camera
            val initialized = camera.initializationFuture
            initialized.addListener({
                if (disposed) return@addListener
                try {
                    initialized.get()
                    camera.cameraSelector = when {
                        camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                        camera.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                        else -> throw IllegalStateException()
                    }
                    camera.setEnabledUseCases(CameraController.IMAGE_CAPTURE)
                    camera.zoomState.observe(owner) { zoom = it }
                    camera.tapToFocusInfoState.observe(owner) { event ->
                        if (event.focusState == CameraController.TAP_TO_FOCUS_STARTED)
                            focus = event.tapPoint?.let(::Focus)
                    }
                    preview.controller = camera
                    camera.bindToLifecycle(owner)
                } catch (_: Exception) { failed = true }
            }, context.mainExecutor)
        } catch (_: Exception) { failed = true }
    }

    fun timeout() {
        if (!streaming && !disposed) failed = true
    }

    fun mode(useVideo: Boolean) {
        val camera = controller ?: return
        if (disposed || output != null || useVideo == video) return
        message = null
        focus = null
        val ratio = zoom?.zoomRatio
        try {
            camera.setEnabledUseCases(if (useVideo) CameraController.VIDEO_CAPTURE else CameraController.IMAGE_CAPTURE)
            video = useVideo
            if (ratio != null) zoomTo(ratio)
        } catch (_: RuntimeException) { message = R.string.camera_mode_error }
    }

    fun zoomTo(ratio: Float) {
        val range = zoom ?: return
        controller?.setZoomRatio(ratio.coerceIn(range.minZoomRatio, range.maxZoomRatio))
    }

    fun capture() {
        val camera = controller ?: return
        if (disposed || !streaming || output != null || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (video && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            message = R.string.microphone_denied
            return
        }
        message = null
        val file = try { model.beginCapture(video) } catch (_: Exception) {
            message = R.string.capture_failed
            return
        }
        output = file
        try {
            if (video) {
                val options = FileOutputOptions.Builder(file).build()
                recording = camera.startRecording(options, AudioConfig.create(true), context.mainExecutor) { event ->
                    when (event) {
                        is VideoRecordEvent.Start -> if (recording != null) recordingStarted = true
                        is VideoRecordEvent.Finalize -> {
                            val saved = !event.hasError() || (event.error == VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE &&
                                event.recordingStats.recordedDurationNanos > 0)
                            finish(file, saved)
                        }
                    }
                }
            } else {
                val options = ImageCapture.OutputFileOptions.Builder(file).build()
                camera.takePicture(options, context.mainExecutor, object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(result: ImageCapture.OutputFileResults) = finish(file, true)
                    override fun onError(error: ImageCaptureException) = finish(file, false)
                })
            }
        } catch (_: Exception) { finish(file, false) }
    }

    fun stop() {
        val running = recording ?: return
        recording = null
        recordingStarted = false
        running.stop()
    }

    private fun finish(file: File, ok: Boolean) {
        if (disposed || output != file) {
            file.delete()
            return
        }
        recording = null
        recordingStarted = false
        output = null
        model.finishCapture(file, ok)
    }

    fun dispose() {
        disposed = true
        stop()
        owner.lifecycle.removeObserver(lifecycleObserver)
        preview.previewStreamState.removeObservers(owner)
        preview.controller = null
        controller?.apply {
            zoomState.removeObservers(owner)
            tapToFocusInfoState.removeObservers(owner)
            unbind()
        }
        output?.let { model.finishCapture(it, false) }
        output = null
    }
}
