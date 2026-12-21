package it.brancatelli.imagobook.android

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl

data class Screen(
    val starting: Boolean = true,
    val instance: String = "",
    val connected: Boolean = false,
    val waiting: Boolean = false,
    val browser: HttpUrl? = null,
    val loading: Boolean = false,
    val error: Problem? = null,
    val account: Author? = null,
    val posts: List<Post> = emptyList(),
    val more: Boolean = false,
    val revision: Int = 0
)

class ImagoModel(
    app: Application,
    private val store: SessionStore,
    private val api: OpenBook
) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, SessionStore(app), OpenBook(ApiTransport()))

    private val state = MutableStateFlow(Screen())
    val screen = state.asStateFlow()

    // All credential and pagination work runs serially. Cancellation prevents old UI results,
    // and a disconnect queues its file removal after any in-flight storage operation.
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private var session: Session? = null
    private var login: Login? = null
    private var timeline = Timeline()
    private var task: Job? = null
    private var retryReset = true

    private fun runWork(action: (Job) -> Screen) {
        task?.cancel()
        state.update { it.copy(loading = true, error = null, browser = null) }
        task = viewModelScope.launch {
            val result = withContext(worker) {
                try {
                    action(coroutineContext.job)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ensureActive()
                    val problem = when (e) {
                        is Failure -> e.problem
                        is IOException -> Problem.NETWORK
                        is java.security.GeneralSecurityException -> Problem.STORAGE
                        else -> Problem.SERVER
                    }
                    val current = state.value
                    val instance = session?.instance ?: login?.instance
                    if (problem == Problem.CLIENT && instance != null) {
                        runCatching { store.register(instance.toString(), null) }
                    }
                    if (problem in listOf(Problem.CLIENT, Problem.SESSION, Problem.STORAGE, Problem.DENIED) || current.starting) {
                        session = null
                        login = null
                        timeline = Timeline()
                        val cleared = runCatching { store.clear() }.isSuccess
                        Screen(false, current.instance, error = if (cleared) problem else Problem.STORAGE)
                    } else {
                        current.copy(error = problem, waiting = login != null)
                    }
                }
            }
            state.value = result.copy(loading = false)
        }
    }

    fun start(callback: String?) {
        if (callback == null && (!state.value.starting || task?.isActive == true)) return
        if (state.value.connected || (task?.isActive == true && !state.value.starting)) return
        runWork {
            val restored = try { store.restore() } catch (_: Exception) { throw Failure(Problem.STORAGE) }
            session = restored.first
            login = restored.second
            val signedIn = session
            val pending = login
            val initial = Screen(false, store.last())
            when {
                signedIn != null -> initial.copy(connected = true, more = true)
                pending == null -> initial
                System.currentTimeMillis() - pending.started !in 0L..600_000L -> {
                    store.clear()
                    login = null
                    initial.copy(error = Problem.CALLBACK)
                }
                callback == null -> initial.copy(waiting = true)
                else -> {
                    val code = OAuth.code(callback, pending, System.currentTimeMillis())
                    store.clear()
                    val credentials = try {
                        api.exchange(pending, code)
                    } catch (e: Failure) {
                        if (e.problem == Problem.CLIENT) store.register(pending.instance.toString(), null)
                        throw e
                    } finally {
                        login = null
                    }
                    persist(credentials)
                    initial.copy(connected = true, more = true)
                }
            }
        }
    }

    private fun persist(credentials: Session) {
        try { store.save(credentials) } catch (_: Exception) { throw Failure(Problem.STORAGE) }
        session = credentials
    }

    fun connect(address: String) {
        if (state.value.loading || state.value.connected) return
        state.update { it.copy(instance = address) }
        runWork {
            val instance = origin(address)
            val client = store.client(instance.toString()) ?: api.register(instance).also {
                store.register(instance.toString(), it)
            }
            val pending = Login(instance, client, OAuth.nonce(), OAuth.nonce(), System.currentTimeMillis())
            store.save(pending)
            login = pending
            Screen(false, store.last(), waiting = true, browser = OAuth.authorize(pending))
        }
    }

    fun browserOpened() = state.update { it.copy(browser = null) }

    fun disconnect(error: Problem? = null) {
        state.value = Screen(false, state.value.instance, loading = true)
        runWork {
            session = null
            login = null
            timeline = Timeline()
            try { store.clear() } catch (_: Exception) { throw Failure(Problem.STORAGE) }
            Screen(false, store.last(), error = error)
        }
    }

    private fun credentials(): Session {
        val current = session ?: throw Failure(Problem.SESSION)
        val now = System.currentTimeMillis()
        if (current.expires > now + 60_000 || (current.refresh == null && current.expires > now)) return current
        return api.refresh(current).also(::persist)
    }

    fun load(reset: Boolean, retry: Boolean = false) {
        val current = state.value
        if (!current.connected || current.loading || (!reset && !current.more)) return
        if (!reset && !retry && current.error != null) return
        retryReset = reset
        runWork { active ->
            val account = if (reset || current.account == null) {
                val auth = credentials()
                try { api.account(auth) }
                catch (e: Failure) {
                    if (e.problem != Problem.SERVER) throw e
                    null
                } catch (_: IOException) { null }
            } else current.account
            val reader = if (reset) Timeline() else timeline
            val posts = reader.load {
                active.ensureActive()
                api.page(credentials(), it)
            }
            timeline = reader
            current.copy(posts = if (reset) posts else current.posts + posts,
                revision = current.revision + if (reset) 1 else 0,
                more = !reader.finished, error = null, account = account)
        }
    }

    fun retry() = load(retryReset || state.value.error == Problem.CURSOR, retry = true)
}
