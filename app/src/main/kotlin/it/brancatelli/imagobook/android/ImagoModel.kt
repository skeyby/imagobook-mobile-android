package it.brancatelli.imagobook.android

import android.app.Application
import androidx.compose.runtime.mutableStateMapOf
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
    val errorStatus: Int? = null,
    val account: Author? = null,
    val posts: List<Post> = emptyList(),
    val more: Boolean = false,
    val revision: Int = 0,
    val key: Int = 0,
    val personId: String? = null,
    val social: SocialLink? = null,
    val profile: Profile? = null,
    val detail: Detail? = null,
    val reader: Timeline = Timeline(),
    val retryReset: Boolean = false
) {
    val followTarget: FollowTarget? get() = when {
        social is SocialLink.Tag -> FollowTarget.Hashtag(social)
        profile != null && account != null && account.id != profile.author.id -> FollowTarget.Person(profile.author.id)
        else -> null
    }
}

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
    private val history = ArrayDeque<Screen>()
    private var screenNumber = 0
    private val reactions = mutableStateMapOf<String, Reaction>()
    private val writes = mutableMapOf<String, Job>()
    private val follows = mutableStateMapOf<FollowTarget, FollowState>()
    private val followJobs = mutableMapOf<FollowTarget, Job>()
    private var reactionRevision = 0L
    private var task: Job? = null
    internal val composer = PostComposer(app, viewModelScope, worker, api, ::credentials,
        { state.value.connected && state.value.key == 0 }, ::disconnect, { load(true) })

    fun reaction(post: Post) = reactions[post.id] ?: Reaction(post)

    private fun resetBrowsing() {
        composer.reset()
        history.clear()
        writes.values.forEach { it.cancel() }
        writes.clear()
        reactions.clear()
        followJobs.values.forEach { it.cancel() }
        followJobs.clear()
        follows.clear()
        reactionRevision++
    }

    override fun onCleared() {
        composer.reset()
        super.onCleared()
    }

    private fun runWork(action: (Job) -> Screen) {
        val expected = reactionRevision
        val stateBefore = state.value
        task?.cancel()
        state.update { it.copy(loading = true, error = null, errorStatus = null, browser = null) }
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
                    val current = state.value.copy(errorStatus = (e as? Failure)?.status)
                    val instance = session?.instance ?: login?.instance
                    if (problem == Problem.CLIENT && instance != null) {
                        runCatching { store.register(instance.toString(), null) }
                    }
                    if (problem in listOf(Problem.CLIENT, Problem.SESSION, Problem.STORAGE, Problem.DENIED) || current.starting) {
                        session = null
                        login = null
                        val cleared = runCatching { store.clear() }.isSuccess
                        Screen(false, current.instance, error = if (cleared) problem else Problem.STORAGE)
                    } else if (problem == Problem.UNAVAILABLE || problem == Problem.FORBIDDEN) {
                        current.copy(error = problem, posts = emptyList(), profile = null,
                            detail = current.detail?.copy(post = null, revealed = false, discussion = Discussion()))
                    } else current.copy(error = problem, waiting = login != null)
                }
            }
            if (!result.connected) resetBrowsing()
            state.value = result.copy(loading = false)
            if (result.connected && expected == reactionRevision && result.error == null) {
                val fresh = if (result.detail != null) {
                    if (result.detail.post !== stateBefore.detail?.post) listOfNotNull(result.detail.post) else emptyList()
                } else if (result.revision != stateBefore.revision) result.posts
                else result.posts.drop(stateBefore.posts.size)
                for (post in fresh) {
                    if (post.id !in writes) reactions[post.id] = Reaction(post)
                }
            }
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
        resetBrowsing()
        state.value = Screen(false, state.value.instance, loading = true)
        runWork {
            val instance = session?.instance
            session = null
            login = null
            if (error == Problem.CLIENT && instance != null) {
                runCatching { store.register(instance.toString(), null) }
            }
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

    fun refresh() {
        val current = state.value
        if (!current.connected || current.loading) return
        val detail = current.detail
        if (detail == null) {
            load(true)
            current.followTarget?.let { follow(it) }
            return
        }
        // A refresh must re-read the canonical post before loading any comments.
        state.value = current.copy(retryReset = true)
        runWork {
            val fresh = api.post(credentials(), detail.source.id)
            val keepConsent = detail.revealed && detail.post?.sameContent(fresh) == true
            val updated = detail.loaded(fresh).copy(revealed = keepConsent)
            current.copy(detail = updated, more = updated.readable, error = null, errorStatus = null, retryReset = false)
        }
    }

    fun load(reset: Boolean, retry: Boolean = false) {
        val current = state.value
        if (!current.connected || current.loading || (!reset && !current.more)) return
        if (!reset && !retry && current.error != null) return
        if (current.detail != null) {
            loadDiscussion(current, current.detail, reset)
            return
        }
        state.value = current.copy(retryReset = reset)
        runWork { active ->
            val profile = when {
                !reset && current.profile != null -> current.profile
                current.profile != null -> api.profile(credentials(), current.profile.author.id, current.social as? SocialLink.Mention)
                current.social is SocialLink.Mention -> api.resolve(credentials(), current.social) { active.ensureActive() }
                current.personId != null -> api.profile(credentials(), current.personId)
                else -> null
            }
            val source = when {
                current.social is SocialLink.Tag -> Source.Hashtag(current.social)
                profile != null -> Source.Person(profile.author.id)
                else -> Source.Home
            }
            val account = if (source == Source.Home && (reset || current.account == null)) {
                val auth = credentials()
                try { api.account(auth) }
                catch (e: Failure) {
                    if (e.problem !in listOf(Problem.SERVER, Problem.UNAVAILABLE, Problem.FORBIDDEN)) throw e
                    null
                } catch (_: IOException) { null }
            } else current.account
            val reader = if (reset) Timeline() else current.reader.snapshot()
            val posts = try {
                reader.load {
                    active.ensureActive()
                    api.page(credentials(), it, source)
                }
            } catch (e: Exception) {
                active.ensureActive()
                val problem = when (e) {
                    is IOException -> Problem.NETWORK
                    is Failure -> if (e.problem in listOf(Problem.SERVER, Problem.CURSOR)) e.problem else throw e
                    else -> throw e
                }
                // Retry from the failed page, even after several pages containing no visual media.
                return@runWork current.copy(account = account, profile = profile, error = problem,
                    errorStatus = (e as? Failure)?.status,
                    reader = if (reset) current.reader else reader, retryReset = reset)
            }
            current.copy(posts = if (reset) posts else current.posts + posts,
                revision = current.revision + if (reset) 1 else 0,
                more = !reader.finished, error = null, account = account, profile = profile,
                reader = reader, retryReset = false)
        }
    }

    private fun open(destination: Screen) {
        val current = state.value
        if (!current.connected) return
        task?.cancel()
        history.addLast(current.copy(loading = false))
        state.value = destination.copy(instance = current.instance, account = current.account, connected = true, starting = false,
            key = ++screenNumber, more = true)
        load(false)
    }

    fun profile(author: Author) {
        if (state.value.profile?.author?.id != author.id) open(Screen(personId = author.id))
    }

    fun navigate(link: SocialLink) {
        val current = state.value
        if (current.social == link) return
        if (link is SocialLink.Mention && current.profile?.handle?.lowercase() == link.handle.lowercase()) return
        open(Screen(social = link))
    }

    fun detail(post: Post, selectedId: String) = open(Screen(detail = Detail(post, selectedId)))

    fun back() {
        if (history.isEmpty()) return
        task?.cancel()
        state.value = history.removeLast()
    }

    private fun loadDiscussion(current: Screen, detail: Detail, reset: Boolean) {
        if (detail.post == null) {
            runWork {
                val loaded = detail.loaded(api.post(credentials(), detail.source.id))
                current.copy(detail = loaded, more = loaded.readable, error = null)
            }
        } else if (detail.readable) {
            val thread = if (reset) Discussion() else detail.discussion
            runWork {
                val updated = thread.append(api.comments(credentials(), detail.source.id, thread.next))
                current.copy(detail = detail.copy(discussion = updated), more = !updated.finished, error = null)
            }
        }
    }

    fun revealDetail(show: Boolean) {
        val current = state.value
        val detail = current.detail ?: return
        if (detail.post?.gated != true || detail.revealed == show) return
        task?.cancel()
        state.value = current.copy(detail = detail.copy(revealed = show, discussion = Discussion()),
            loading = false, error = null, more = show, retryReset = false)
        if (show) load(false)
    }

    fun retry() {
        val current = state.value
        if (current.detail != null && current.retryReset) return refresh()
        val invalid = current.error in listOf(Problem.CURSOR, Problem.FORBIDDEN, Problem.UNAVAILABLE)
        load(current.retryReset || invalid, retry = true)
    }

    fun followState(target: FollowTarget) = follows[target]

    fun follow(target: FollowTarget, expected: FollowStatus? = null) {
        val current = state.value
        if (!current.connected || current.followTarget != target || target in followJobs) return
        if (expected != null && follows[target]?.status != expected) return
        follows[target] = FollowState(status = follows[target]?.status, busy = true)
        followJobs[target] = viewModelScope.launch {
            val updated = try {
                withContext(worker) {
                    val auth = credentials()
                    ensureActive()
                    api.updateFollow(auth, target, expected) { ensureActive() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is Failure && e.problem in listOf(Problem.SESSION, Problem.CLIENT, Problem.STORAGE)) {
                    disconnect(e.problem)
                    return@launch
                }
                val code = (e as? Failure)?.status
                val issue = when {
                    expected == null && code in listOf(404, 405, 501) -> FollowIssue.UNAVAILABLE
                    expected == null -> FollowIssue.READ
                    code == 422 || code == 403 -> FollowIssue.REFUSED
                    else -> FollowIssue.UNCONFIRMED
                }
                FollowState(issue = issue, httpStatus = code)
            }
            followJobs.remove(target)
            follows[target] = updated
        }
    }

    fun react(post: Post, readOnly: Boolean = false) {
        val previous = reaction(post)
        if (!state.value.connected || previous.busy || (!readOnly && previous.mustRead)) return
        reactionRevision++
        reactions[post.id] = previous.copy(busy = true)
        writes[post.id] = viewModelScope.launch {
            val updated = try {
                withContext(worker) {
                    val auth = credentials()
                    ensureActive()
                    api.react(auth, post.id, previous, readOnly) { ensureActive() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is Failure && e.problem in listOf(Problem.SESSION, Problem.CLIENT, Problem.STORAGE)) {
                    disconnect(e.problem)
                    return@launch
                }
                previous.copy(issue = previous.issue ?: LikeIssue.REJECTED, status = (e as? Failure)?.status)
            }
            writes.remove(post.id)
            reactionRevision++
            reactions[post.id] = updated
        }
    }
}
