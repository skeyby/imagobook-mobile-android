package it.brancatelli.imagobook.android

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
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
import java.util.concurrent.CopyOnWriteArrayList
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
        "personProfile":{"personName":"Alex","personSummary":"Appunti di **viaggio**\n\nVivo a #Helsinki."}}"""
    private val images = CopyOnWriteArrayList<String>()
    private val photos = """[
        {"mediaId":"$person","mediaMimeType":"image/jpeg","mediaUrl":"https://example.org/reply/a",
         "mediaPreviewUrl":"https://example.org/thumb","mediaAltText":"Lago"},
        {"mediaId":"01900000-0000-7000-8000-000000000003","mediaMimeType":"audio/mpeg",
         "mediaUrl":"https://example.org/song","mediaAltText":"Registrazione"},
        {"mediaId":"$post","mediaMimeType":"image/jpeg","mediaUrl":"https://example.org/reply/b",
         "mediaWidth":1,"mediaHeight":1,"mediaAltText":"Bosco"}]"""
    @Volatile private var attachments = "[]"
    @Volatile private var hidden = false
    private val comment get() = """{"commentId":"$person","commentPostId":"$post","commentParentId":null,
        "commentHidden":$hidden,"commentAuthor":$author,"commentContent":"Che bella luce!","commentAttachments":$attachments}"""
    private val profiles = AtomicInteger()
    private val profilePages = AtomicInteger()
    @Volatile private var headerFailure = false
    @Volatile private var feedFailure = false
    @Volatile private var moderation = false
    @Volatile private var blocked = false
    @Volatile private var blockedBy = false
    private val unblocks = AtomicInteger()
    private val deletionCalls = AtomicInteger()
    @Volatile private var deletionStatus = 204
    private val sent = AtomicInteger()
    private val recipient = "01900000-0000-7000-8000-000000000022"
    private val likes = AtomicInteger()
    private val timelines = AtomicInteger()
    private val comments = AtomicInteger()
    private val details = AtomicInteger()
    @Volatile private var commentStatus = 200
    @Volatile private var removed = false
    @Volatile private var changed = false
    @Volatile private var uncertain = false
    @Volatile private var limited = false

    @Volatile private var withInfo = false
    private fun entry(detail: Boolean) = """{"postId":"$post","postAuthor":$author,
        ${if (withInfo) """"postGenerator":{"name":"ImagoBook","platform":"iOS"},"postPublishedAt":"2026-12-22T13:00:00Z",
            "postAttributes":{"postLocation":{"locationName":"Helsinki","locationCountryName":"Finlandia"}},""" else ""}
        "postContent":"Un viaggio","postCW":$detail,"postCWText":"Avviso",
        "postAttachments":[
            {"mediaId":"$person","mediaMimeType":"image/jpeg","mediaUrl":"https://example.org/a","mediaPreviewUrl":"https://example.org/preview/a","mediaAltText":"Fiume","mediaExif":{"make":"Nikon","model":"Nikon Z 6","focalLength":"50","iso":"200","fNumber":"2.8","exposureTime":"1/250"}},
            {"mediaId":"$post","mediaMimeType":"image/jpeg","mediaUrl":"https://example.org/b","mediaAltText":"Ponte"}],
        "postVisibility":"public","postMyInteractions":{"postDirectAnnounced":false,"postLiked":${likes.get() > 0}}}"""

    @Before fun start() {
        val loader = ImageLoader.Builder(app).components {
            add(Interceptor { chain ->
                images.add(chain.request.data.toString())
                val height = if (chain.request.data.toString().endsWith("/a")) 800 else 600
                SuccessResult(ColorImage(0xff6090ab.toInt(), 1000, height), chain.request, DataSource.MEMORY)
            })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        store.save(Session(origin("https://example.org"), "public", "dummy", null, Long.MAX_VALUE))
        val api = OpenBook(Transport { request ->
            when (request.url.encodedPath) {
                "/rest/v1/me/delete/code" -> Reply(204, "")
                "/rest/v1/me/delete" -> { deletionCalls.incrementAndGet(); Reply(deletionStatus, "") }
                "/rest/v1/instance" -> Reply(200, """{"instanceName":"Imago Social",
                    "instanceDescription":"Fotografia e viaggi","instanceRulesUrl":"https://example.org/rules",
                    "instanceContactEmail":"info@example.org","instancePrivacyPolicyUrl":"https://example.org/privacy"}""")
                "/rest/v1/me/blocks" -> Reply(200, if (blocked) "[" + author.replace(person, recipient).replace("Alex", "Sara") + "]" else "[]")
                "/rest/v1/persons/$recipient/block" -> {
                    when (request.method) {
                        "PUT" -> blocked = true
                        "DELETE" -> { unblocks.incrementAndGet(); blocked = false }
                        else -> check(request.method == "GET")
                    }
                    Reply(200, """{"blocking":$blocked,"blockedBy":$blockedBy}""")
                }
                "$POSTS/$post/reports", "$POSTS/$post/comments/$person/reports" -> {
                    sent.incrementAndGet()
                    Reply(204, "")
                }
                "/rest/v1/me" -> Reply(200, """{"myPerson":$profile}""")
                "/rest/v1/persons/$recipient" -> Reply(200, profile.replace(person, recipient)
                    .replace("Alex", "Sara").replace("alex", "sara"))
                "/rest/v1/persons/$recipient/posts" -> Reply(200, "[]")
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
                        else -> Reply(200, if (moderation) entry(changed).replace(author,
                            author.replace(person, recipient).replace("Alex", "Sara")) else entry(changed))
                    }
                }
                "$POSTS/$post/announce" -> Reply(204, "")
                "/rest/v1/search" -> Reply(200, """{"profiles":[{"personId":"$recipient",
                    "personUsername":"sara","personDomain":"example.org","personName":"Sara"}]}""")
                "/rest/v1/persons/$recipient/messages" -> { sent.incrementAndGet(); Reply(201, "") }
                "$POSTS/$post/comments" -> {
                    if (request.method == "POST") {
                        sent.incrementAndGet()
                        return@Transport Reply(201, comment.replace(person, recipient).replace("Che bella luce!", "Ciao!"))
                    }
                    comments.incrementAndGet()
                    if (commentStatus == 404) changed = true
                    Reply(commentStatus, if (moderation) "[" + comment.replace(author,
                        author.replace(person, recipient).replace("Alex", "Sara")) + "]" else "[$comment]")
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
            else if (state.deleted) MaterialTheme { LoginScreen(state, {}, {}) }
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

    @Test fun feedsAndDetailsLoadOriginals() {
        waitFor(hasContentDescription("Fiume"))
        ui.waitUntil(5000) { "https://example.org/a" in images }
        assertFalse("https://example.org/preview/a" in images)
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Che bella luce!"))
        ui.waitUntil(5000) { "https://example.org/a" in images }
        ui.onNodeWithContentDescription("Indietro").performClick()
        ui.waitForIdle()
        images.clear()
        ui.onNodeWithText("Alex").performClick()
        waitFor(hasText("@alex@example.org"))
        waitFor(hasContentDescription("Fiume"))
        ui.waitUntil(5000) { "https://example.org/a" in images }
        assertFalse("https://example.org/preview/a" in images)
    }

    @Test fun singleTapSelectsPhotoAndShowsOnlyItsExif() {
        withInfo = true
        val node = hasContentDescription("Fiume") and hasClickAction()
        waitFor(node)
        val photo = ui.onNode(node)
        photo.performTouchInput {
            down(0, centerLeft + androidx.compose.ui.geometry.Offset(200f, 0f))
            down(1, centerRight - androidx.compose.ui.geometry.Offset(200f, 0f))
            moveBy(1, androidx.compose.ui.geometry.Offset(80f, 0f))
            up(1)
            up(0)
        }
        ui.waitForIdle()
        assertEquals(0, details.get())
        val actions = photo.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        ui.runOnIdle { assertTrue(actions.single { it.label == "Ingrandisci foto" }.action()) }
        ui.onNodeWithText("Chiudi").performClick()
        photo.performTouchInput { click() }
        waitFor(hasText("Helsinki", substring = true))
        ui.onNodeWithText("50 mm · f/2.8 · 1/250 s · ISO 200").assertExists()
        waitFor(hasText("Che bella luce!"))
        snapshot("post-new")
        ui.onNodeWithContentDescription("Foto successiva").performClick()
        waitFor(hasContentDescription("Foto 2 di 2"))
        ui.onNodeWithText("Nikon Z 6").assertDoesNotExist()
        assertEquals(0, likes.get())
    }

    private fun openDeletion() {
        ui.onNodeWithContentDescription("Account").performClick()
        ui.onNodeWithText("Scollega istanza").assertDoesNotExist()
        snapshot("menu-new")
        ui.onNodeWithText("Impostazioni").performClick()
        waitFor(hasText("Imago Social"))
        ui.waitForIdle()
        snapshot("settings-top")
        ui.onNodeWithText("Elimina definitivamente il tuo account", substring = true).performScrollTo()
        snapshot("settings-bottom")
        ui.onNodeWithText("Elimina account").performClick()
        ui.onNodeWithText("Invia codice via email").performClick()
        waitFor(hasSetTextAction())
        ui.waitForIdle()
        snapshot("code")
        ui.onNode(hasSetTextAction()).performTextInput("00123456")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        ui.onNode(hasText("Elimina account OpenBook") and hasClickAction()).performClick()
        waitFor(hasText("Elimina definitivamente"))
        assertEquals(0, deletionCalls.get())
    }

    @Test fun deletionOnlyAfterFinalConfirmationClearsSession() {
        openDeletion()
        ui.onNodeWithText("Annulla").performClick()
        assertEquals(0, deletionCalls.get())
        assertNotNull(store.restore().first)
        ui.onNode(hasText("Elimina account OpenBook") and hasClickAction()).performClick()
        ui.onNodeWithText("Elimina definitivamente").performClick()
        waitFor(hasText("Account OpenBook eliminato."))
        assertEquals(1, deletionCalls.get())
        assertNull(store.restore().first)
    }

    @Test fun unconfirmedDeletionDoesNotSignOutOrResubmit() {
        deletionStatus = 503
        openDeletion()
        ui.onNodeWithText("Elimina definitivamente").performClick()
        waitFor(hasText("Eliminazione non confermata", substring = true))
        ui.onNodeWithText("Invia codice via email").assertDoesNotExist()
        assertEquals(1, deletionCalls.get())
        assertNotNull(store.restore().first)
    }

    private fun tap(text: String) {
        val control = hasText(text) and hasClickAction()
        waitFor(control)
        ui.onNode(control).performClick()
    }

    private fun openBlockedProfile() {
        blocked = true
        ui.onNodeWithContentDescription("Account").performClick()
        tap("Impostazioni")
        waitFor(hasText("Imago Social"))
        tap("Account bloccati")
        tap("Sara")
        waitFor(hasContentDescription("Sblocca Sara"))
        ui.onNodeWithText("Account bloccato").assertIsDisplayed()
        ui.onNodeWithText("Appunti di viaggio", substring = true).assertDoesNotExist()
    }

    @Test fun profileLockConfirmsBeforeUnblockingAndReloadsProfile() {
        openBlockedProfile()
        snapshot("profile-lock")
        val lock = ui.onNodeWithContentDescription("Sblocca Sara")
        lock.performClick()
        tap("Chiudi")
        assertEquals(0, unblocks.get())
        lock.performClick()
        tap("Sblocca account")
        waitFor(hasText("Account sbloccato"))
        tap("Chiudi")
        waitFor(hasText("Appunti di viaggio", substring = true))
        lock.assertDoesNotExist()
        assertEquals(1, unblocks.get())
    }

    @Test fun profileLockDisappearsWhenOnlyTheOtherPersonsBlockRemains() {
        blockedBy = true
        openBlockedProfile()
        ui.onNodeWithContentDescription("Sblocca Sara").performClick()
        tap("Sblocca account")
        waitFor(hasText("Account sbloccato"))
        tap("Chiudi")
        waitFor(hasText("I post di questo profilo non sono disponibili."))
        ui.onNodeWithContentDescription("Sblocca Sara").assertDoesNotExist()
        ui.onNodeWithText("Appunti di viaggio", substring = true).assertDoesNotExist()
        assertEquals(1, unblocks.get())
    }

    @Test fun reportBlockAndUnblockInSettings() {
        moderation = true
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Che bella luce!"))
        ui.onNodeWithContentDescription("Azioni commento").performClick()
        tap("Segnala commento")
        tap("Molestie")
        ui.waitForIdle()
        snapshot("report")
        tap("Invia")
        waitFor(hasText("Segnalazione ricevuta"))
        assertEquals(1, sent.get())
        tap("Chiudi")
        ui.onNodeWithContentDescription("Azioni post").performClick()
        tap("Blocca account")
        tap("Blocca account")
        waitFor(hasText("Account bloccato"))
        tap("Chiudi")
        ui.onNodeWithContentDescription("Indietro").performClick()
        ui.onNodeWithText("Un viaggio").assertDoesNotExist()
        ui.onNodeWithContentDescription("Account").performClick()
        tap("Impostazioni")
        waitFor(hasText("Imago Social"))
        ui.waitForIdle()
        snapshot("settings")
        tap("Account bloccati")
        waitFor(hasText("Sara"))
        tap("Sblocca account")
        tap("Sblocca account")
        waitFor(hasText("Account sbloccato"))
        assertFalse(blocked)
    }

    @Test fun commentShareAndBoost() {
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Che bella luce!"))
        ui.onNodeWithText("Scrivi un commento").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Ciao!")
        ui.onNodeWithText("Invia").performClick()
        waitFor(hasText("Commento pubblicato"))
        ui.onNodeWithText("Chiudi").performClick()
        ui.onNodeWithText("Ciao!").assertExists()
        ui.onNodeWithContentDescription("Azioni post").performClick()
        ui.onNodeWithText("Condividi su OpenBook").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("sara")
        ui.onNodeWithText("Cerca").performClick()
        waitFor(hasText("@sara@example.org", substring = true))
        ui.onNodeWithText("@sara@example.org", substring = true).performClick()
        ui.onNode(hasSetTextAction()).performTextInput("Guarda questa foto")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        ui.waitForIdle()
        snapshot("share")
        ui.onNodeWithText("Invia").performClick()
        waitFor(hasText("Messaggio salvato sull’istanza"))
        ui.onNodeWithText("Chiudi").performClick()
        assertEquals(2, sent.get())
        ui.onNodeWithContentDescription("Azioni post").performClick()
        ui.onNodeWithText("Rilancia post").performClick()
        ui.onNode(hasText("Rilancia post") and hasClickAction()).performClick()
        waitFor(hasText("Rilancio aggiornato"))
        ui.onNodeWithText("Chiudi").performClick()
        ui.onNodeWithContentDescription("Azioni post").performClick()
        ui.onNodeWithText("Annulla rilancio").assertExists()
    }

    @Test fun likesAndPagerSelectionAreSharedAcrossNavigation() {
        ui.onNodeWithContentDescription("Foto successiva").performClick()
        val second = hasContentDescription("Ponte") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        waitFor(second)
        ui.onNode(second).performTouchInput { doubleClick() }
        waitFor(hasContentDescription("Mi piace"))
        assertEquals(1, likes.get())
        val photo = ui.onNode(second).fetchSemanticsNode().boundsInRoot
        val counter = ui.onNodeWithContentDescription("Foto 2 di 2").fetchSemanticsNode().boundsInRoot
        assertEquals(photo.center.x, counter.center.x, 2f)
        assertTrue(counter.top > photo.center.y)
        ui.onNodeWithContentDescription("Foto successiva").assertIsNotEnabled()
        ui.onNodeWithText("Alex").performClick()
        waitFor(hasText("@alex@example.org"))
        ui.onNodeWithText("Appunti di viaggio", substring = true).assertExists()
        ui.onNodeWithContentDescription("Mi piace").assertExists()
        ui.onNodeWithContentDescription("Indietro").performClick()
        ui.onNodeWithContentDescription("Foto 2 di 2").assertExists()
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Che bella luce!"))
        ui.onNodeWithContentDescription("Foto 2 di 2").assertExists()
        waitFor(second)
        val actions = ui.onNode(second).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        ui.runOnIdle {
            assertTrue(actions.single { it.label == "Rimuovi Mi piace" }.action())
        }
        ui.waitUntil(5000) { likes.get() == 0 }
        ui.onNodeWithContentDescription("Indietro").performClick()
        ui.onNodeWithContentDescription("Foto 2 di 2").assertExists()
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
        assertTrue(ui.onNodeWithContentDescription("Fiume").fetchSemanticsNode().config
            .getOrNull(SemanticsActions.CustomActions).orEmpty().none { it.label == "Metti Mi piace" })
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

    @Test fun cancellingDisconnectKeepsAccountAndSettings() {
        ui.onNodeWithContentDescription("Account").performClick()
        ui.onNodeWithText("Impostazioni").performClick()
        waitFor(hasText("Imago Social"))
        ui.onNodeWithText("Scollega istanza").performScrollTo().performClick()
        ui.onNodeWithText("Rimuovere la sessione", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Chiudi").performClick()
        ui.onNodeWithText("Impostazioni").assertIsDisplayed()
        assertNotNull(store.restore().first)
    }

    @Test fun settingsReturnsFromProfileAndBackToFeed() {
        snapshot("home-new")
        ui.onNodeWithContentDescription("Account").performClick()
        ui.onNodeWithText("Impostazioni").performClick()
        waitFor(hasText("Imago Social"))
        ui.onNodeWithText("@alex@example.org").performClick()
        waitFor(hasText("Appunti di viaggio", substring = true))
        snapshot("bio-new")
        ui.onNodeWithContentDescription("Indietro").performClick()
        waitFor(hasText("Imago Social"))
        ui.onNodeWithContentDescription("Indietro").performClick()
        ui.onNodeWithText("Un viaggio").assertExists()
    }

    @Test fun accountMenuOpensOwnProfile() {
        ui.onNodeWithContentDescription("Account").performClick()
        ui.onNode(hasText("Alex") and hasAnyAncestor(isPopup())).performClick()
        waitFor(hasText("@alex@example.org"))
        ui.onNodeWithContentDescription("Condividi profilo").assertHasClickAction()
        ui.onNodeWithContentDescription("Azioni account").assertDoesNotExist()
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

    @Test fun hiddenReplyDoesNotExposeTextOrMedia() {
        hidden = true
        attachments = photos
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Commento oscurato"))
        ui.onNodeWithText("Che bella luce!").assertDoesNotExist()
        assertFalse(images.any { "/reply/" in it })
        ui.waitForIdle()
        snapshot("hidden")
    }

    @Test fun missingCommentsRecheckPostAndHonorTheNewWarning() {
        commentStatus = 404
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Mostra contenuto"))
        assertEquals(2, details.get())
        assertEquals(1, comments.get())
        ui.onNodeWithContentDescription("Indietro").performClick()
        waitFor(hasText("Mostra contenuto"))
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

    @Test fun commentPhotosUseOriginalsAndKeepThePostPagerAndLikesIndependent() {
        attachments = photos
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasContentDescription("Lago"))
        fun control(label: String) = hasContentDescription(label) and hasAnyAncestor(hasTestTag("comment-$person"))
        val lake = ui.onNodeWithContentDescription("Lago")
        val forest = ui.onNodeWithContentDescription("Bosco")
        fun checkHeight(node: SemanticsNodeInteraction, ratio: Float) {
            ui.waitUntil(5000) {
                node.fetchSemanticsNode().size.let { it.width > 0 && kotlin.math.abs(it.width * ratio - it.height) < 1f }
            }
        }
        checkHeight(lake, .8f)
        val list = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        list.performScrollToIndex(2)
        lake.assertIsDisplayed()
        assertTrue(lake.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty()
            .none { it.label == "Metti Mi piace" })
        lake.performTouchInput { doubleClick() }
        ui.onNode(control("Foto precedente")).assertIsNotEnabled()
        ui.onNode(control("Foto successiva")).performClick()
        waitFor(control("Foto 2 di 2"))
        checkHeight(forest, .6f)
        ui.onNode(control("Foto successiva")).assertIsNotEnabled()
        ui.onNodeWithText("Registrazione").assertExists()
        assertTrue(images.containsAll(listOf("https://example.org/reply/a", "https://example.org/reply/b")))
        assertFalse(images.contains("https://example.org/thumb"))
        assertFalse(images.contains("https://example.org/song"))
        forest.performTouchInput { swipeRight() }
        waitFor(control("Foto 1 di 2"))
        ui.onNode(control("Foto successiva")).performClick()
        waitFor(control("Foto 2 di 2"))
        ui.onNodeWithContentDescription("Apri profilo di Alex").performClick()
        waitFor(hasText("@alex@example.org"))
        ui.onNodeWithContentDescription("Indietro").performClick()
        waitFor(control("Foto 2 di 2"))
        ui.onNodeWithContentDescription("Fiume").assertExists()
        assertEquals(0, likes.get())
    }

    @Test fun changedWarningBlocksCommentRequestsAndCoverClearsTheThread() {
        attachments = photos
        changed = true
        ui.onNodeWithText("Un viaggio").performClick()
        waitFor(hasText("Mostra contenuto"))
        assertEquals(0, comments.get())
        assertFalse(images.any { "/reply/" in it })
        ui.onNodeWithText("Mostra contenuto").performClick()
        waitFor(hasText("Che bella luce!"))
        waitFor(hasContentDescription("Lago"))
        assertEquals(1, comments.get())
        ui.onNodeWithContentDescription("Nascondi contenuto").performClick()
        ui.onNodeWithContentDescription("Lago").assertDoesNotExist()
        ui.onNodeWithText("Registrazione").assertDoesNotExist()
        ui.onNodeWithText("Che bella luce!").assertDoesNotExist()
        ui.onNodeWithText("Un viaggio").assertDoesNotExist()
        ui.onNodeWithText("Mostra contenuto").performClick()
        waitFor(hasText("Che bella luce!"))
        assertEquals(2, comments.get())
    }
}
