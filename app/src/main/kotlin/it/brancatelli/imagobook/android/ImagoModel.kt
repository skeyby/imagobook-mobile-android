package it.brancatelli.imagobook.android

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

data class ReadIssue(val problem: Problem, val status: Int? = null)

private fun Exception.readIssue(): ReadIssue = when (this) {
    is CancellationException -> throw this
    is Failure -> when (problem) {
        Problem.SESSION, Problem.CLIENT, Problem.STORAGE, Problem.DENIED -> throw this
        else -> ReadIssue(problem, status)
    }
    is IOException -> ReadIssue(Problem.NETWORK)
    else -> ReadIssue(Problem.SERVER)
}

data class AccountState(val person: Author? = null, val loading: Boolean = false, val issue: ReadIssue? = null)

data class Screen(
    val starting: Boolean = true,
    val instance: String = "",
    val connected: Boolean = false,
    val waiting: Boolean = false,
    val browser: HttpUrl? = null,
    val loading: Boolean = false,
    val error: Problem? = null,
    val errorStatus: Int? = null,
    val profileIssue: ReadIssue? = null,
    val loadingProfile: Boolean = false,
    val posts: List<Post> = emptyList(),
    val more: Boolean = false,
    val revision: Int = 0,
    val key: Int = 0,
    val personId: String? = null,
    val social: SocialLink? = null,
    val profile: Profile? = null,
    val relation: Restriction? = null,
    val detail: Detail? = null,
    val reader: Timeline = Timeline(),
    val deleted: Boolean = false,
    val settings: Boolean = false,
    val instanceInfo: InstanceInfo? = null,
    val retryReset: Boolean = false
) {
    fun followTarget(account: Author?): FollowTarget? = when {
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
    constructor(app: Application) : this(app, SessionStore(app), OpenBook(ApiTransport().localized { app.getString(R.string.app_language) }))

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
    // Home is the only feed allowed to complete underneath another screen.
    private val pendingHomeDetails = mutableMapOf<String, Post?>()
    private var homeTask: Job? = null
    private var refreshAfterPublication = false
    private var accountTask: Job? = null
    var account by mutableStateOf(AccountState())
        private set
    var homeLoading by mutableStateOf(false)
        private set
    internal val composer = PostComposer(app, viewModelScope, worker, api, { credentials() },
        { state.value.connected && state.value.key == 0 }, ::disconnect, {
            if (homeLoading) refreshAfterPublication = true else refreshHome()
        })

    fun reaction(post: Post) = reactions[post.id] ?: Reaction(post)

    private val restrictions = mutableStateMapOf<String, Restriction>()
    private var blockVersion = 0L
    internal var blocksUnavailable by mutableStateOf(false)
        private set
    internal fun relation(id: String) = restrictions[id]
    private fun restrictedIds() = restrictions.filterValues { it.restricted }.keys
    private fun updateBlock(id: String, result: Restriction) {
        blockVersion++
        val previous = restrictions.put(id, result)
        if (!result.restricted && previous?.restricted != true) return
        val target = FollowTarget.Person(id)
        followJobs.remove(target)?.cancel()
        follows.remove(target)
    }

    private fun filterBlocked() {
        val ids = restrictedIds()
        for (i in history.indices) history[i] = history[i].withRestrictions(ids)
        state.value = state.value.withRestrictions(ids)
    }

    internal fun applyBlock(id: String, result: Restriction) {
        updateBlock(id, result)
        if (result.restricted) filterBlocked()
    }

    internal fun recordBlocks(authors: List<Author>, complete: Boolean) {
        if (complete) {
            val outgoing = authors.mapTo(mutableSetOf()) { it.id }
            for ((id, previous) in restrictions.toMap()) {
                if (previous.blocking && id !in outgoing) updateBlock(id, previous.copy(blocking = false))
            }
        }
        for (person in authors) updateBlock(person.id, Restriction(true, relation(person.id)?.blockedBy == true))
        filterBlocked()
    }

    internal fun unsupportedBlocks() { blocksUnavailable = true }

    internal var panel by mutableStateOf<ActionPanel?>(null)
        private set
    private var panelJob: Job? = null
    internal val uncertainBoosts = mutableStateMapOf<String, Boolean>()

    internal fun showPanel(next: ActionPanel?) {
        if (panel?.busy == true || !state.value.connected) return
        panel = next
    }

    internal var deletionUnavailable by mutableStateOf(false)
    internal var deletionUncertain by mutableStateOf(false)

    internal fun confirmDeletion(panel: DeletionPanel, challenge: DeletionChallenge, code: String) {
        if (deletionUnavailable || deletionUncertain || challenge.remaining() <= 0) {
            panel.failed(CodeExpired(), this)
            return
        }
        perform(panel, { auth ->
            challenge.confirm(this, auth, code, System.currentTimeMillis())
            session = null
            login = null
            runCatching { store.afterDeletion() }.isSuccess
        }, bound = true) { cleaned ->
            val instance = state.value.instance
            resetBrowsing()
            state.value = Screen(false, instance, deleted = true, error = if (cleaned) null else Problem.STORAGE)
            coil3.SingletonImageLoader.get(getApplication<Application>()).memoryCache?.clear()
        }
    }

    internal fun <T> perform(panel: ActionPanel, action: OpenBook.(Session) -> T,
                             bound: Boolean = false, renewEarly: Boolean = false, done: (T) -> Unit) {
        if (this.panel !== panel || panel.busy || !state.value.connected) return
        panel.busy = true
        panel.error = null
        panel.status = null
        panelJob = viewModelScope.launch {
            try {
                val result = withContext(worker) {
                    val auth = if (bound) session ?: throw CodeExpired() else credentials(renewEarly)
                    ensureActive()
                    api.action(auth)
                }
                if (this@ImagoModel.panel === panel) done(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                if (e is Failure && e.problem in listOf(Problem.SESSION, Problem.CLIENT, Problem.STORAGE)) {
                    disconnect(e.problem)
                    return@launch
                }
                panel.failed(e, this@ImagoModel)
            } finally {
                panel.busy = false
            }
        }
    }

    internal fun createdComment(post: Post, comment: Comment?) {
        val current = state.value
        val detail = current.detail ?: return
        if (!detail.readable || detail.post?.sameContent(post) != true) return
        if (comment == null) refresh()
        else state.value = current.copy(detail = detail.copy(discussion = detail.discussion.created(comment)))
    }

    internal fun boosted(post: Post) {
        val current = state.value
        val detail = current.detail ?: return
        if (detail.post?.id != post.id) return
        val updated = detail.post.copy(directBoost = post.directBoost != true)
        state.value = current.copy(detail = detail.copy(post = updated))
        for (i in history.indices) history[i] = history[i].reconcile(post.id, updated)
        if (homeLoading) pendingHomeDetails[post.id] = updated
    }

    private fun resetBrowsing() {
        panelJob?.cancel()
        panel = null
        uncertainBoosts.clear()
        restrictions.clear()
        blocksUnavailable = false
        deletionUnavailable = false
        deletionUncertain = false
        blockVersion++
        composer.reset()
        refreshAfterPublication = false
        history.clear()
        pendingHomeDetails.clear()
        accountTask?.cancel()
        accountTask = null
        account = AccountState()
        homeTask?.cancel()
        homeTask = null
        homeLoading = false
        task?.cancel()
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

    // A Home refresh can finish while a profile or post is still on top of it.
    private fun display(screen: Screen) {
        if (screen.connected && screen.key == 0) {
            homeLoading = screen.loading
            if (history.isNotEmpty()) {
                history[0] = screen
                return
            }
        }
        state.value = screen
    }

    private fun runWork(stateBefore: Screen = state.value, action: (Job) -> Screen) {
        val expected = reactionRevision
        val expectedBlocks = blockVersion
        val home = stateBefore.connected && stateBefore.key == 0
        if (home) {
            homeTask?.cancel()
            pendingHomeDetails.clear()
        } else task?.cancel()
        display(stateBefore.copy(loading = true, error = null, errorStatus = null, browser = null))
        val job = viewModelScope.launch {
            if (home) accountTask?.join()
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
                    val current = stateBefore.copy(errorStatus = (e as? Failure)?.status)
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
            if (result.connected && expectedBlocks == blockVersion && result.relation != null &&
                result.profile != null && result.relation !== stateBefore.relation) {
                applyBlock(result.profile.author.id, result.relation)
            }
            val canonical = result.detail
            if (canonical != null && (result.error in listOf(Problem.UNAVAILABLE, Problem.FORBIDDEN) ||
                    result.error == null && canonical.post !== stateBefore.detail?.post)) {
                val id = canonical.source.id
                if (canonical.post != null) uncertainBoosts.remove(id)
                for (i in history.indices) history[i] = history[i].reconcile(id, canonical.post)
                if (homeLoading) pendingHomeDetails[id] = canonical.post
            }
            var completed = result.copy(loading = false, loadingProfile = false)
            if (completed.profile?.author?.id?.let { relation(it)?.restricted } == true)
                completed = completed.copy(posts = emptyList(), more = false)
            if (home) {
                for ((id, post) in pendingHomeDetails) completed = completed.reconcile(id, post)
                pendingHomeDetails.clear()
            }
            display(completed.withRestrictions(restrictedIds()))
            if (result.connected && expected == reactionRevision && result.error == null) {
                val fresh = if (result.detail != null) {
                    if (result.detail.post !== stateBefore.detail?.post) listOfNotNull(result.detail.post) else emptyList()
                } else if (completed.revision != stateBefore.revision) completed.posts
                else completed.posts.drop(stateBefore.posts.size)
                for (post in fresh) {
                    if (post.id !in writes) reactions[post.id] = Reaction(post)
                }
            }
            if (home && refreshAfterPublication) {
                refreshAfterPublication = false
                refreshHome()
            }
        }
        if (home) homeTask = job else task = job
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
                signedIn != null -> initial.copy(instance = signedIn.instance.toString().removeSuffix("/"), connected = true, more = true)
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
                    initial.copy(instance = credentials.instance.toString().removeSuffix("/"), connected = true, more = true)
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
        state.update { it.copy(instance = address, deleted = false) }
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

    private fun credentials(renewEarly: Boolean = false): Session {
        val current = session ?: throw Failure(Problem.SESSION)
        val now = System.currentTimeMillis()
        val margin = 60_000L + if (renewEarly) DeletionChallenge.LIFETIME else 0L
        if (current.expires > now + margin || (current.refresh == null && current.expires > now)) return current
        return api.refresh(current).also(::persist)
    }

    fun loadAccount() {
        if (!state.value.connected || account.loading) return
        val previous = account.person
        account = AccountState(previous, loading = true)
        accountTask = viewModelScope.launch {
            account = try {
                val person = withContext(worker) { api.account(credentials()) }
                if (previous == null && !blocksUnavailable) {
                    val revision = blockVersion
                    try {
                        val page = withContext(worker) { api.blocks(credentials(), null) }
                        if (revision == blockVersion) recordBlocks(page.authors, page.next == null)
                    } catch (e: Exception) {
                        ensureActive()
                        if (e.readIssue().status in listOf(404, 405, 501)) unsupportedBlocks()
                    }
                }
                AccountState(person)
            } catch (e: Exception) {
                ensureActive()
                if (e is Failure && e.problem in listOf(Problem.SESSION, Problem.CLIENT, Problem.STORAGE, Problem.DENIED)) {
                    disconnect(e.problem)
                    return@launch
                }
                val issue = e.readIssue()
                val retain = issue.problem != Problem.UNAVAILABLE && issue.problem != Problem.FORBIDDEN
                AccountState(previous.takeIf { retain }, issue = issue)
            }
        }
    }

    fun refreshHome() {
        val home = history.firstOrNull() ?: state.value
        if (home.connected && home.key == 0 && !home.loading) loadFeed(home, reset = true)
    }

    fun refresh() {
        val current = state.value
        if (!current.connected || current.loading) return
        val detail = current.detail
        if (detail == null) {
            load(true)
            current.followTarget(account.person)?.let { follow(it) }
            return
        }
        // A refresh must re-read the canonical post before loading any comments.
        state.value = current.copy(retryReset = true)
        runWork {
            val fresh = api.post(credentials(), detail.source.id)
            val updated = detail.refreshed(fresh)
            current.copy(detail = updated, more = updated.readable, error = null, errorStatus = null, retryReset = false)
        }
    }

    fun load(reset: Boolean, retry: Boolean = false) {
        val current = state.value
        if (!current.connected || current.loading || (!reset && !current.more)) return
        if (!reset && !retry && current.error != null) return
        if (current.settings) {
            runWork { current.copy(instanceInfo = api.info(credentials()), more = false, error = null) }
            return
        }
        if (current.detail != null) {
            if (panel != null) return
            loadDiscussion(current, current.detail, reset)
            return
        }
        loadFeed(current, reset, retry)
    }

    fun retryProfile() {
        val current = state.value
        if (!current.connected || current.loading || current.profileIssue == null) return
        // A mention has no trusted feed until the handle resolves to a verified profile.
        if (current.social is SocialLink.Mention) loadFeed(current, reset = true)
        else runWork(current.copy(loadingProfile = true)) { active -> readProfile(current, active) }
    }

    private fun readProfile(current: Screen, active: Job): Screen {
        val mention = current.social as? SocialLink.Mention
        return try {
            val person = if (mention != null) api.resolve(credentials(), mention) { active.ensureActive() }
                else api.profile(credentials(), checkNotNull(current.personId))
            val relation = if (person.author.id == account.person?.id || blocksUnavailable) null else try {
                api.blockStatus(credentials(), person.author.id)
            } catch (e: Exception) {
                active.ensureActive()
                e.readIssue() // Never swallow terminal authentication failures.
                null
            }
            current.copy(profile = person, profileIssue = null, relation = relation)
        } catch (e: Exception) {
            active.ensureActive()
            val issue = e.readIssue()
            val clear = mention != null || issue.problem == Problem.UNAVAILABLE || issue.problem == Problem.FORBIDDEN
            current.copy(profile = current.profile.takeUnless { clear }, profileIssue = issue)
        }
    }

    private fun loadFeed(current: Screen, reset: Boolean, retry: Boolean = false) {
        if (current.key == 0 && (reset || account == AccountState())) loadAccount()
        val mention = current.social is SocialLink.Mention
        val header = (current.personId != null || mention) && !retry &&
            (reset || current.profile == null && current.profileIssue == null)
        runWork(current.copy(retryReset = reset, loadingProfile = header)) { active ->
            val page = if (header) readProfile(current, active) else current
            if (header && page.relation?.restricted == true)
                return@runWork page.copy(posts = emptyList(), more = false, reader = Timeline(), retryReset = false)
            if (mention && page.profile == null) {
                return@runWork page.copy(posts = emptyList(), more = false, reader = Timeline(),
                    error = null, errorStatus = null, retryReset = false)
            }
            val source = when {
                current.social is SocialLink.Tag -> Source.Hashtag(current.social)
                current.personId != null -> Source.Person(current.personId)
                mention -> Source.Person(checkNotNull(page.profile).author.id)
                else -> Source.Home
            }
            val reader = if (reset) Timeline() else current.reader.snapshot()
            val posts = try {
                reader.load {
                    active.ensureActive()
                    api.page(credentials(), it, source)
                }
            } catch (e: Exception) {
                active.ensureActive()
                val issue = e.readIssue()
                val clear = issue.problem == Problem.UNAVAILABLE || issue.problem == Problem.FORBIDDEN ||
                    mention && page.profile?.author?.id != current.profile?.author?.id
                return@runWork page.copy(error = issue.problem, errorStatus = issue.status,
                    posts = if (clear) emptyList() else current.posts,
                    reader = if (reset) current.reader else reader, retryReset = reset || clear)
            }
            page.copy(posts = if (reset) posts else current.posts + posts,
                revision = current.revision + if (reset) 1 else 0,
                more = !reader.finished, error = null, errorStatus = null,
                reader = reader, retryReset = false)
        }
    }

    private fun open(destination: Screen) {
        val current = state.value
        if (!current.connected) return
        task?.cancel()
        history.addLast(if (current.key == 0) current else current.copy(loading = false, loadingProfile = false))
        state.value = destination.copy(instance = current.instance, connected = true, starting = false,
            key = ++screenNumber, more = true)
        load(false)
    }

    fun settings() = open(Screen(settings = true))

    fun profile(author: Author) {
        if (!author.deleted && state.value.profile?.author?.id != author.id) open(Screen(personId = author.id))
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
        if (state.value.settings) load(false)
    }

    private fun loadDiscussion(current: Screen, detail: Detail, reset: Boolean) {
        if (detail.post == null) {
            runWork {
                val loaded = detail.loaded(api.post(credentials(), detail.source.id))
                current.copy(detail = loaded, more = loaded.readable, error = null)
            }
        } else if (detail.readable) {
            val thread = if (reset) Discussion() else detail.discussion
            runWork { active ->
                val updated = try {
                    val page = api.comments(credentials(), detail.source.id, thread.next)
                    detail.copy(discussion = thread.append(page))
                } catch (e: Failure) {
                    active.ensureActive()
                    // A legacy comments endpoint and a deleted post can both return 404.
                    val parent = when (e.status) {
                        405, 501 -> detail
                        404 -> {
                            val fresh = try { api.post(credentials(), detail.source.id) }
                            catch (error: Exception) {
                                active.ensureActive()
                                val issue = error.readIssue()
                                if (issue.problem in listOf(Problem.UNAVAILABLE, Problem.FORBIDDEN)) throw error
                                return@runWork current.copy(detail = detail.copy(discussion = Discussion()),
                                    more = false, error = issue.problem, errorStatus = issue.status, retryReset = true)
                            }
                            detail.refreshed(fresh)
                        }
                        else -> throw e
                    }
                    parent.copy(discussion = Discussion(finished = true, unsupported = true))
                }
                current.copy(detail = updated, more = !updated.discussion.finished, error = null, errorStatus = null)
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
        if (!current.connected || current.followTarget(account.person) != target || target in followJobs) return
        if (target is FollowTarget.Person && relation(target.id)?.restricted == true) return
        if (expected != null && follows[target]?.status != expected) return
        if (expected == FollowStatus.NONE && target is FollowTarget.Person && current.profile?.canRequest != true) return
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
        if (relation(post.author.id)?.restricted == true) return
        if (panel != null || !state.value.connected || previous.busy || (!readOnly && previous.mustRead)) return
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

internal fun Screen.reconcile(id: String, fresh: Post?): Screen {
    if (detail != null) return this
    return copy(posts = posts.mapNotNull { old ->
        if (old.id != id) old
        else fresh?.takeIf { it.visuals.isNotEmpty() }?.copy(sharedBy = old.sharedBy)
    })
}
