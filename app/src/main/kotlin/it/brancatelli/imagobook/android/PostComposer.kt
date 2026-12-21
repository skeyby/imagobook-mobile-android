package it.brancatelli.imagobook.android

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.*

internal enum class DraftWork { CAPTURE, IMPORT, LOCATION, SEND, CHECK }
internal enum class LocationIssue { DENIED, DISABLED, UNAVAILABLE }

internal data class ComposeState(
    val draft: Draft? = null,
    val busy: DraftWork? = null,
    val locationIssue: LocationIssue? = null,
    val issue: UploadIssue? = null,
    val status: Int? = null,
    val result: Publication? = null
) {
    val editing get() = draft != null && result == null && (busy == null || busy == DraftWork.LOCATION)
    val canPublish get() = editing && busy == null && draft!!.altLength <= 1000
}

internal class PostComposer(
    private val app: Application,
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher,
    private val api: OpenBook,
    private val credentials: () -> Session,
    private val canOpen: () -> Boolean,
    private val disconnect: (Problem) -> Unit,
    private val refresh: () -> Unit
) {
    var state by mutableStateOf<ComposeState?>(null)
        private set
    private var capture: File? = null
    private var task: Job? = null

    fun open() {
        if (state == null && canOpen()) state = ComposeState()
    }

    fun reset() {
        task?.cancel()
        task = null
        state?.draft?.media?.file?.delete()
        capture?.delete()
        capture = null
        state = null
    }

    fun close(discard: Boolean = false) {
        val current = state ?: return
        val published = current.result == Publication.Published
        if (current.busy == DraftWork.SEND || current.busy == DraftWork.CAPTURE) return
        if (current.draft != null && !published && current.result !is Publication.Accepted && !discard) return
        reset()
        if (published) refresh()
    }

    fun beginCapture(video: Boolean): File {
        val current = checkNotNull(state)
        check(current.draft == null && current.busy == null && capture == null)
        val file = app.draftTemp(if (video) ".mp4" else ".jpg")
        capture = file
        state = ComposeState(busy = DraftWork.CAPTURE)
        return file
    }

    fun unavailable() {
        if (state?.busy == null) state = state?.copy(issue = UploadIssue.CAMERA)
    }

    fun finishCapture(file: File, ok: Boolean) {
        // A callback from a disposed camera must never complete a later capture.
        if (capture != file) return
        capture = null
        state = ComposeState()
        if (!ok) {
            file.delete()
            unavailable()
        } else prepare(file) { app.prepareMedia(file) }
    }

    fun select(uri: Uri) = prepare(null) { app.importMedia(uri) }

    private fun prepare(captured: File?, read: () -> DraftFile) {
        val current = state
        if (current == null || current.busy != null || current.draft != null) {
            captured?.delete()
            return
        }
        state = ComposeState(busy = DraftWork.IMPORT)
        task = scope.launch {
            var temp = captured
            try {
                val media = withContext(Dispatchers.IO) { read().also { temp = it.file } }
                state = ComposeState(draft = Draft(media))
                temp = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state = ComposeState(issue = UploadIssue.IMPORT)
            } finally { temp?.delete() }
        }
    }

    fun edit(change: Draft.() -> Draft) {
        val current = state?.takeIf { it.editing } ?: return
        val draft = current.draft ?: return
        state = current.copy(draft = draft.change(), issue = null, status = null)
    }

    fun cancelLocation() {
        val current = state ?: return
        if (current.busy == DraftWork.LOCATION) {
            task?.cancel()
            state = ComposeState(current.draft)
        } else edit { copy(location = null) }
    }

    fun locate(granted: Boolean) {
        val current = state?.takeIf { it.editing && it.busy == null } ?: return
        if (!granted) {
            state = current.copy(locationIssue = LocationIssue.DENIED)
            return
        }
        state = current.copy(busy = DraftWork.LOCATION, locationIssue = null)
        task = scope.launch {
            val point = try {
                app.currentCityCoordinates()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                state = state?.copy(busy = null, locationIssue = LocationIssue.DENIED)
                return@launch
            } catch (_: Exception) { null }
            // Text and visibility can change while the provider is resolving the location.
            val latest = state?.copy(busy = null) ?: return@launch
            val available = app.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled
            state = when {
                point != null -> latest.copy(draft = latest.draft!!.copy(location = point))
                available == false -> latest.copy(locationIssue = LocationIssue.DISABLED)
                else -> latest.copy(locationIssue = LocationIssue.UNAVAILABLE)
            }
        }
    }

    fun allowRetry() {
        val current = state ?: return
        if (current.result == Publication.Uncertain) state = ComposeState(current.draft)
    }

    fun submit() {
        val current = state?.takeIf { it.canPublish } ?: return
        sendOrCheck(current, null)
    }

    fun checkStatus() {
        val current = state?.takeIf { it.busy == null } ?: return
        val id = (current.result as? Publication.Accepted)?.id ?: return
        sendOrCheck(current, id)
    }

    private fun sendOrCheck(current: ComposeState, monitor: String?) {
        val work = if (monitor == null) DraftWork.SEND else DraftWork.CHECK
        state = current.copy(busy = work, issue = null, status = null)
        task = scope.launch {
            try {
                val receipt = withContext(worker) {
                    val auth = credentials()
                    ensureActive()
                    if (monitor != null) api.publication(auth, monitor)
                    else api.submit(auth, current.draft!!) { ensureActive() }
                }
                state = ComposeState(current.draft, result = receipt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UploadError) {
                state = ComposeState(current.draft, issue = e.issue, status = e.status)
            } catch (e: Exception) {
                if (e is Failure && e.problem in listOf(Problem.SESSION, Problem.CLIENT, Problem.STORAGE)) {
                    disconnect(e.problem)
                } else {
                    val issue = if (monitor == null) UploadIssue.PREFLIGHT else UploadIssue.CHECK
                    state = current.copy(issue = issue, status = (e as? Failure)?.status)
                }
            }
        }
    }
}
