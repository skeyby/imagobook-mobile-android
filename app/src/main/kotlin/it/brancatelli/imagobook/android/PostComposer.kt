package it.brancatelli.imagobook.android

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.*

internal enum class DraftWork { CAPTURE, LIMITS, PICK, IMPORT, LOCATION, SEND, CHECK }
internal enum class LocationIssue { DENIED, DISABLED, UNAVAILABLE }

internal data class ComposeState(
    val draft: Draft? = null,
    val busy: DraftWork? = null,
    val locationIssue: LocationIssue? = null,
    val issue: UploadIssue? = null,
    val status: Int? = null,
    val addingCapture: Boolean = false,
    val pickerCapacity: Int = 0,
    val progress: UploadProgress? = null,
    val stopping: Boolean = false,
    val result: Publication? = null
) {
    val editing get() = !addingCapture && draft != null && result == null && (busy == null || busy == DraftWork.LOCATION)
    val canPublish get() = editing && busy == null && draft!!.valid
}

internal class PostComposer(
    private val app: Application,
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher,
    private val api: OpenBook,
    private val credentials: () -> Session,
    private val canOpen: () -> Boolean,
    private val disconnect: (Problem) -> Unit,
    private val refresh: () -> Unit,
    private val importFile: (Uri) -> DraftFile = app::importMedia
) {
    var state by mutableStateOf<ComposeState?>(null)
        private set
    private var capture: File? = null
    private var task: Job? = null

    private var transfer: Upload? = null
    private var limits: UploadLimits? = null
    private val version by lazy { app.packageManager.getPackageInfo(app.packageName, 0).versionName }

    fun open() {
        if (state == null && canOpen()) state = ComposeState()
    }

    fun reset() {
        transfer?.stop()
        transfer = null
        limits = null
        val files = state?.draft?.items.orEmpty().map { it.media.file }
        val pending = task
        pending?.cancel()
        task = null
        if (pending == null) files.forEach { it.delete() }
        else pending.invokeOnCompletion { files.forEach { it.delete() } }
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
        check((current.draft == null || current.addingCapture) && current.busy == null && capture == null)
        val file = app.draftTemp(if (video) ".mp4" else ".jpg")
        capture = file
        state = current.copy(busy = DraftWork.CAPTURE, issue = null)
        return file
    }

    fun unavailable() {
        if (state?.busy == null) state = state?.copy(issue = UploadIssue.CAMERA)
    }

    fun finishCapture(file: File, ok: Boolean) {
        // A callback from a disposed camera must never complete a later capture.
        if (capture != file) return
        capture = null
        state = state?.copy(busy = null)
        if (!ok) {
            file.delete()
            unavailable()
        } else prepare(file, emptyList())
    }

    fun requestSource(camera: Boolean) {
        val current = state?.takeIf { it.busy == null && it.result == null } ?: return
        val clean = current.copy(issue = null, status = null)
        state = clean.copy(busy = DraftWork.LIMITS)
        task = scope.launch {
            try {
                val policy = withContext(worker) { UploadLimits(api.uploadLimits(credentials())) }
                val remaining = policy.remaining(current.draft?.items?.size ?: 0)
                limits = policy
                state = if (camera) clean.copy(addingCapture = true)
                    else clean.copy(busy = DraftWork.PICK, pickerCapacity = remaining)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (e is Failure && e.problem in listOf(Problem.SESSION, Problem.CLIENT, Problem.STORAGE))
                    disconnect(e.problem)
                else state = current.copy(issue = (e as? UploadError)?.issue ?: UploadIssue.PREFLIGHT,
                    status = (e as? Failure)?.status)
            }
        }
    }

    fun returnToDraft() {
        val current = state ?: return
        if (current.busy == DraftWork.CAPTURE || current.busy == DraftWork.SEND) return
        task?.cancel()
        limits = null
        state = ComposeState(current.draft)
    }

    fun picked(uris: List<Uri>, failed: Boolean = false) {
        val current = state?.takeIf { it.busy == DraftWork.PICK } ?: return
        state = current.copy(busy = null, pickerCapacity = 0)
        if (failed || uris.isEmpty() || uris.size > current.pickerCapacity) limits = null
        if (failed || uris.size > current.pickerCapacity) {
            state = state?.copy(issue = if (failed) UploadIssue.IMPORT else UploadIssue.FULL)
        } else if (uris.isNotEmpty()) prepare(null, uris)
    }

    private fun prepare(captured: File?, uris: List<Uri>) {
        val current = state ?: return
        val policy = limits
        limits = null
        state = current.copy(busy = DraftWork.IMPORT, issue = null)
        task = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val files = mutableListOf<DraftItem>()
            var committed = false
            try {
                withContext(Dispatchers.IO) {
                    fun add(file: DraftFile) {
                        files.add(DraftItem(file))
                        policy?.validate(file)
                    }
                    if (captured != null) add(app.prepareMedia(captured))
                    else for (uri in uris) {
                        ensureActive()
                        add(importFile(uri))
                    }
                }
                val old = current.draft
                val draft = old?.copy(items = old.items + files, index = old.items.size)
                    ?: Draft(files.toList(), version = version)
                state = ComposeState(draft)
                committed = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                state = ComposeState(current.draft, issue = (e as? UploadError)?.issue ?: UploadIssue.IMPORT)
            } finally {
                if (!committed) {
                    captured?.delete()
                    files.forEach { it.media.file.delete() }
                }
            }
        }
    }

    fun remove(file: File) {
        val draft = state?.takeIf { it.editing }?.draft ?: return
        val updated = draft.without(file)
        if (updated === draft) return
        edit { updated }
        file.delete()
    }

    fun edit(change: Draft.() -> Draft) {
        val current = state?.takeIf { it.editing } ?: return
        val draft = current.draft ?: return
        val updated = draft.change()
        if (draft != updated) state = current.copy(draft = updated, issue = null, status = null)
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

    fun stop() {
        val current = state?.takeIf { it.busy == DraftWork.SEND } ?: return
        if (transfer?.stop() == true) {
            task?.cancel()
            transfer = null
            state = ComposeState(current.draft)
        } else state = current.copy(stopping = true)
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
        var attempt: Upload? = null
        if (monitor == null) attempt = Upload { progress ->
            scope.launch {
                val latest = state
                if (transfer === attempt && latest?.busy == DraftWork.SEND && !latest.stopping)
                    state = latest.copy(progress = progress)
            }
        }
        transfer = attempt
        task = scope.launch {
            try {
                val receipt = withContext(worker) {
                    val auth = credentials()
                    ensureActive()
                    if (monitor != null) api.publication(auth, monitor)
                    else api.submit(auth, current.draft!!, attempt) { ensureActive() }
                }
                state = ComposeState(current.draft, result = receipt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: UploadError) {
                ensureActive()
                state = ComposeState(current.draft, issue = e.issue, status = e.status)
            } catch (e: Exception) {
                ensureActive()
                if (e is Failure && e.problem in listOf(Problem.SESSION, Problem.CLIENT, Problem.STORAGE)) {
                    disconnect(e.problem)
                } else {
                    val issue = if (monitor == null) UploadIssue.PREFLIGHT else UploadIssue.CHECK
                    state = current.copy(issue = issue, status = (e as? Failure)?.status)
                }
            } finally {
                if (transfer === attempt) transfer = null
            }
        }
    }
}
