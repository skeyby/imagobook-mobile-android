package it.brancatelli.imagobook.android

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.SuccessResult
import java.util.concurrent.atomic.AtomicInteger
import org.junit.*
import org.junit.Assert.*

@OptIn(coil3.annotation.DelicateCoilApi::class)
class BrowseTest {
    @get:Rule val ui = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = SessionStore(app, "browse-test")
    private val person = "01900000-0000-7000-8000-000000000001"
    private val post = "01900000-0000-7000-8000-000000000002"
    private val author = """{"personId":"$person","personUsername":"alex","personName":"Alex"}"""
    private val profile = """{"personId":"$person","personUsername":"alex","personDomain":"example.org",
        "personStatus":"active","personAttributes":{"personSuspended":false,"personFollowApproval":false},
        "personProfile":{"personName":"Alex","personSummary":"Appunti di **viaggio**"}}"""
    private val comment = """{"commentId":"$person","commentPostId":"$post","commentParentId":null,
        "commentAuthor":$author,"commentContent":"Che bella luce!"}"""
    private val profiles = AtomicInteger()
    private val profilePages = AtomicInteger()
    @Volatile private var headerFailure = false
    @Volatile private var feedFailure = false
    private val likes = AtomicInteger()
    private val timelines = AtomicInteger()
    private val comments = AtomicInteger()
    private val details = AtomicInteger()
    @Volatile private var commentStatus = 200
    @Volatile private var removed = false
    @Volatile private var changed = false
    @Volatile private var uncertain = false
    @Volatile private var limited = false

    private fun entry(detail: Boolean) = """{"postId":"$post","postAuthor":$author,
        "postContent":"Un viaggio","postCW":$detail,"postCWText":"Avviso",
        "postAttachments":[
            {"mediaId":"$person","mediaMimeType":"image/jpeg","mediaUrl":"https://example.org/a","mediaAltText":"Fiume"},
            {"mediaId":"$post","mediaMimeType":"image/jpeg","mediaUrl":"https://example.org/b","mediaAltText":"Ponte"}],
        "postMyInteractions":{"postLiked":${likes.get() > 0}}}"""

    @Before fun start() {
        val loader = ImageLoader.Builder(app).components {
            add(Interceptor { chain ->
                val height = if (chain.request.data.toString().endsWith("/a")) 800 else 600
                SuccessResult(ColorImage(0xff6090ab.toInt(), 1000, height), chain.request, DataSource.MEMORY)
            })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        store.save(Session(origin("https://example.org"), "public", "dummy", null, Long.MAX_VALUE))
        val api = OpenBook(Transport { request ->
            when (request.url.encodedPath) {
                "/rest/v1/me" -> Reply(200, """{"myPerson":$profile}""")
                "/rest/v1/persons/$person" -> {
                    profiles.incrementAndGet()
                    if (headerFailure) Reply(503, "") else Reply(200, profile)
                }
                POSTS -> {
                    val page = timelines.incrementAndGet()
                    val data = entry(false).replace("Un viaggio", if (page == 1) "Un viaggio" else "Viaggio aggiornato")
                    Reply(200, "[$data]")
                }
                "/rest/v1/persons/$person/posts" -> {
                    profilePages.incrementAndGet()
                    if (feedFailure) Reply(403, "") else Reply(200, "[" + entry(false) + "]")
                }
                "$POSTS/$post" -> {
                    details.incrementAndGet()
                    when {
                        limited -> Reply(429, "")
                        removed && comments.get() > 0 -> Reply(404, "")
                        else -> Reply(200, entry(changed))
                    }
                }
                "$POSTS/$post/comments" -> {
                    comments.incrementAndGet()
                    if (commentStatus == 404) changed = true
                    Reply(commentStatus, "[$comment]")
                }
                "$POSTS/$post/like" -> {
                    if (limited) return@Transport Reply(429, "")
                    if (request.method == "PUT") likes.incrementAndGet() else likes.decrementAndGet()
                    if (uncertain) Reply(503, "") else Reply(204, "")
                }
                else -> error("Unexpected endpoint")
            }
        })
        val model = ImagoModel(app, store, api)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { model.start(null) }
        ui.setContent {
            val state = model.screen.collectAsState().value
            if (state.connected) MaterialTheme { Browse(state, model) }
        }
        waitFor(hasText("Un viaggio"))
    }

    @After fun finish() {
        store.clear()
        SingletonImageLoader.reset()
    }

    private fun waitFor(matcher: SemanticsMatcher) {
        ui.waitUntil(8000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun likesAndPagerSelectionAreSharedAcrossNavigation() {
        ui.onNodeWithContentDescription("Successivo").performClick()
        val second = hasContentDescription("Ponte") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        waitFor(second)
        ui.onNode(second).performTouchInput { doubleClick() }
        waitFor(hasContentDescription("Mi piace"))
        assertEquals(1, likes.get())
        ui.onNodeWithText("Alex").performClick()
        waitFor(hasText("@alex@example.org"))
        ui.onNodeWithText("Appunti di viaggio").assertExists()
        ui.onNodeWithContentDescription("Mi piace").assertExists()
        ui.onNodeWithContentDescription("Indietro").performClick()
        ui.onNodeWithText("2 / 2").assertExists()
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Che bella luce!"))
        ui.onNodeWithText("2 / 2").assertExists()
        waitFor(second)
        val actions = ui.onNode(second).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        ui.runOnIdle {
            assertTrue(actions.single { it.label == "Rimuovi Mi piace" }.action())
        }
        ui.waitUntil(5000) { likes.get() == 0 }
        ui.onNodeWithContentDescription("Indietro").performClick()
        ui.onNodeWithText("2 / 2").assertExists()
        ui.onNodeWithContentDescription("Mi piace").assertDoesNotExist()
    }

    @Test fun ambiguousWriteRequiresVerificationWithoutResubmitting() {
        uncertain = true
        val first = hasContentDescription("Fiume") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        waitFor(first)
        ui.onNode(first).performTouchInput { doubleClick() }
        waitFor(hasText("Verifica stato"))
        ui.onNodeWithText("HTTP 503", substring = true).assertExists()
        ui.onNodeWithContentDescription("Mi piace").assertDoesNotExist()
        ui.onNode(first).assertDoesNotExist()
        ui.onNodeWithText("Verifica stato").performClick()
        waitFor(hasContentDescription("Mi piace"))
        assertEquals(1, likes.get())
    }

    @Test fun rateLimitIsVisibleOnLikeAndDetailAndRetryOnlyReads() {
        limited = true
        val first = hasContentDescription("Fiume") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        waitFor(first)
        ui.onNode(first).performTouchInput { doubleClick() }
        waitFor(hasText("Troppe richieste", substring = true))
        ui.onNodeWithText("HTTP 429", substring = true).assertExists()
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Riprova"))
        ui.onNodeWithText("HTTP 429", substring = true).assertExists()
        limited = false
        ui.onNodeWithText("Riprova").performClick()
        waitFor(hasText("Che bella luce!"))
        ui.onNodeWithText("HTTP 429", substring = true).assertDoesNotExist()
        assertEquals(0, likes.get())
    }

    @Test fun homeRefreshFromDetailDoesNotChangeTheOpenDiscussion() {
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Che bella luce!"))
        ui.onNodeWithContentDescription("Account").performClick()
        ui.onNodeWithText("example.org").assertExists()
        ui.onNodeWithText("Aggiorna Home").performClick()
        ui.waitUntil(5000) { timelines.get() == 2 }
        ui.onNodeWithText("Che bella luce!").assertExists()
        assertEquals(1, comments.get())
        ui.onNodeWithContentDescription("Indietro").performClick()
        waitFor(hasText("Viaggio aggiornato"))
        assertEquals(2, timelines.get())
    }

    @Test fun failedHeaderCanRetryWithoutReplacingTheProfileFeed() {
        headerFailure = true
        ui.onNodeWithText("Alex").performClick()
        waitFor(hasText("Riprova a caricare il profilo"))
        ui.onNodeWithText("Un viaggio").assertExists()
        headerFailure = false
        ui.onNodeWithText("Riprova a caricare il profilo").performClick()
        waitFor(hasText("@alex@example.org"))
        assertEquals(2, profiles.get())
        assertEquals(1, profilePages.get())
    }

    @Test fun failedProfileFeedRetainsHeaderAndRetriesOnlyPosts() {
        feedFailure = true
        ui.onNodeWithText("Alex").performClick()
        waitFor(hasText("Riprova"))
        ui.onNodeWithText("@alex@example.org").assertExists()
        feedFailure = false
        ui.onNodeWithText("Riprova").performClick()
        waitFor(hasText("Un viaggio"))
        assertEquals(1, profiles.get())
        assertEquals(2, profilePages.get())
    }

    @Test fun accountMenuOpensOwnProfile() {
        ui.onNodeWithContentDescription("Account").performClick()
        ui.onNode(hasText("Alex") and hasAnyAncestor(isPopup())).performClick()
        waitFor(hasText("@alex@example.org"))
        ui.onNodeWithContentDescription("Segui").assertDoesNotExist()
        ui.onNodeWithContentDescription("Verifica stato").assertDoesNotExist()
        ui.onNodeWithContentDescription("Indietro").performClick()
        ui.onNodeWithText("Un viaggio").assertExists()
    }

    @Test fun pullToRefreshChecksThePostBeforeReloadingComments() {
        val list = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        fun pull() = list.performTouchInput { swipeDown(startY = height * .25f, endY = height * .9f) }
        pull()
        waitFor(hasText("Viaggio aggiornato"))
        ui.onNodeWithText("Viaggio aggiornato").performClick()
        waitFor(hasText("Che bella luce!"))
        changed = true
        pull()
        waitFor(hasText("Mostra contenuto"))
        ui.onNodeWithText("Che bella luce!").assertDoesNotExist()
        assertEquals(1, comments.get())
        ui.onNodeWithText("Mostra contenuto").performClick()
        waitFor(hasText("Che bella luce!"))
        pull()
        ui.waitUntil(5000) { comments.get() == 3 }
        waitFor(hasText("Che bella luce!"))
        assertEquals(2, timelines.get())
        assertEquals(0, likes.get())
    }

    @Test fun missingCommentsRecheckPostAndHonorTheNewWarning() {
        commentStatus = 404
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Mostra contenuto"))
        assertEquals(2, details.get())
        assertEquals(1, comments.get())
        ui.onNodeWithText("Un viaggio").assertDoesNotExist()
        ui.onNodeWithText(app.getString(R.string.comments_unsupported)).assertDoesNotExist()
    }

    @Test fun unsupportedCommentsLeaveThePostVisibleWithoutRetrying() {
        commentStatus = 405
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText(app.getString(R.string.comments_unsupported)))
        ui.onNodeWithText("Un viaggio").assertExists()
        ui.onNodeWithText("Riprova").assertDoesNotExist()
        ui.onNodeWithText("Nessun commento disponibile.").assertDoesNotExist()
        assertEquals(1, details.get())
        assertEquals(1, comments.get())
    }

    @Test fun missingParentIsNotReportedAsAnUnsupportedCommentsEndpoint() {
        commentStatus = 404
        removed = true
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Riprova"))
        ui.onNodeWithText("Un viaggio").assertDoesNotExist()
        ui.onNodeWithText(app.getString(R.string.comments_unsupported)).assertDoesNotExist()
        assertEquals(2, details.get())
    }

    @Test fun changedWarningBlocksCommentRequestsAndCoverClearsTheThread() {
        changed = true
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Mostra contenuto"))
        assertEquals(0, comments.get())
        ui.onNodeWithText("Mostra contenuto").performClick()
        waitFor(hasText("Che bella luce!"))
        assertEquals(1, comments.get())
        ui.onNodeWithContentDescription("Nascondi contenuto").performClick()
        ui.onNodeWithText("Che bella luce!").assertDoesNotExist()
        ui.onNodeWithText("Un viaggio").assertDoesNotExist()
        ui.onNodeWithText("Mostra contenuto").performClick()
        waitFor(hasText("Che bella luce!"))
        assertEquals(2, comments.get())
    }
}
