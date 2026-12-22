package it.brancatelli.imagobook.android

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class AppTest {
    @get:Rule val ui = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val base = origin("https://example.org")
    private val store = SessionStore(app, "probe")

    @Test fun warningHidesCaptionAndResetsOutsideViewport() {
        val visible = mutableStateOf(true)
        val media = Media("m", "invalid", null, "video/mp4", null, null, null)
        val post = Post("p", Author("a","Alex",null,null), "Didascalia riservata", true,
            "Avviso", listOf(media, media.copy(id = "m2")), false, null)
        val model = ImagoModel(app, store, OpenBook(Transport { error("Unexpected request") }))
        ui.setContent { MaterialTheme { PostRow(post, visible.value, false, model) } }
        ui.onNodeWithText("Avviso").assertExists()
        ui.onNodeWithText(post.content).assertDoesNotExist()
        ui.onNodeWithText("Mostra contenuto").performClick()
        ui.onNodeWithText(post.content).assertExists()
        ui.onNodeWithContentDescription("Allegato successivo").performClick()
        ui.onNodeWithContentDescription("Allegato 2 di 2").assertExists()
        ui.runOnIdle { visible.value = false }
        ui.waitForIdle()
        ui.runOnIdle { visible.value = true }
        ui.onNodeWithText(post.content).assertDoesNotExist()
        ui.onNodeWithText("Avviso").assertExists()
    }

    @Test fun readingLinksPrepareExternalActionsWithoutCallingOrSending() {
        for ((url, action) in listOf("tel:+39061234567" to Intent.ACTION_DIAL,
            "mailto:alex@example.org?subject=Test" to Intent.ACTION_SENDTO,
            "https://example.org/photo" to Intent.ACTION_VIEW)) {
            val intent = requireNotNull(readingIntent(url))
            assertEquals(action, intent.action)
            assertEquals(url, intent.dataString)
            assertNull(intent.extras)
        }
        for (url in listOf("file:///data", "intent://dial", "http://example.org", "tel:*123%23",
            "mailto:", "https://user@example.org", OAuth.REDIRECT)) assertNull(readingIntent(url))
    }

    @Test fun contactLinksOnlyOpenOnTap() {
        val intents = mutableListOf<Intent>()
        val handler = object : UriHandler {
            override fun openUri(uri: String) { intents.add(requireNotNull(readingIntent(uri))) }
        }
        ui.setContent {
            CompositionLocalProvider(LocalUriHandler provides handler) {
                RichText("[Scrivi](mailto:alex@example.org) [Chiama](tel:+39061234567)", { error("Social link") })
            }
        }
        val node = ui.onNodeWithText("Scrivi Chiama", useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(intents.isEmpty())
        for (index in listOf(2, 9)) {
            val point = layouts.single().getBoundingBox(index).center
            node.performTouchInput { click(point) }
            ui.waitForIdle()
        }
        assertEquals(listOf(Intent.ACTION_SENDTO, Intent.ACTION_DIAL), intents.map { it.action })
    }

    @Test fun callbackResolvesToOurActivityAndRecreationKeepsAddress() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(OAuth.REDIRECT + "?state=test&code=sample"))
            .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageName)
        assertEquals(MainActivity::class.java.name, intent.resolveActivity(app.packageManager)?.className)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            ui.onNode(hasSetTextAction()).performTextReplacement("http://insecure.example.org")
            scenario.recreate()
            ui.onNode(hasSetTextAction()).assertTextContains("http://insecure.example.org")
            ui.onNodeWithText("Accedi con OpenBook").performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithText(app.getString(R.string.bad_origin)).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    private fun main(action: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(action)
    private fun ready(model: ImagoModel) = runBlocking {
        withTimeout(8000) { model.screen.first { !it.loading && !it.starting } }
    }

    @Test fun loginAcceptsBareDomainAfterInvalidAddress() {
        val loginStore = SessionStore(app, "loginHost")
        loginStore.clear()
        loginStore.register("https://punk.kitchen/", null)
        val model = ImagoModel(app, loginStore, OpenBook(Transport { request ->
            assertEquals("https://punk.kitchen/oauth/register", request.url.toString())
            Reply(201, """{"client_id":"test-app"}""")
        }))
        main { model.start(null) }
        ready(model)
        ui.setContent {
            MaterialTheme { LoginScreen(model.screen.collectAsState().value, model::connect, {}) }
        }
        val field = ui.onNode(hasSetTextAction())
        val message = ui.onNodeWithText(app.getString(R.string.bad_origin))
        for (invalid in listOf("http://punk.kitchen", "https:/", "punk.kitchen:", "https://punk.kitchen:/")) {
            field.performTextReplacement(invalid)
            field.performImeAction()
            assertEquals(Problem.ORIGIN, ready(model).error)
            message.assertExists()
        }
        field.performTextReplacement("punk.kitchen")
        message.assertDoesNotExist()
        ui.onNodeWithText(app.getString(R.string.connect)).performClick()
        val browser = requireNotNull(ready(model).browser)
        assertEquals("https://punk.kitchen/oauth/authorize", browser.newBuilder().query(null).build().toString())
        loginStore.clear()
    }

    @Test fun encryptedLoginSurvivesRestartAndOnlyConsumesCodeOnce() {
        store.clear()
        store.register(base.toString(), null)
        var exchanges = 0
        val api = OpenBook(Transport {
            when (it.url.encodedPath) {
                "/oauth/register" -> Reply(201, """{"client_id":"test-app"}""")
                "/oauth/token" -> {
                    exchanges++
                    Reply(200, """{"access_token":"sample-bearer","token_type":"Bearer","expires_in":900}""")
                }
                else -> error("Unexpected endpoint")
            }
        })
        val model = ImagoModel(app, store, api)
        main { model.start(null) }
        ready(model)
        main { model.connect(base.toString()) }
        val oauth = ready(model).browser!!
        val restored = ImagoModel(app, store, api)
        val callback = OAuth.REDIRECT + "?code=sample&state=" + oauth.queryParameter("state")
        main { restored.start(callback) }
        assertTrue(ready(restored).connected)
        assertFalse(File(app.noBackupFilesDir, "probe.bin").readText().contains("sample-bearer"))
        assertEquals("sample-bearer", SessionStore(app, "probe").restore().first?.token)
        val reopened = ImagoModel(app, store, api)
        main { reopened.start(callback) }
        assertTrue(ready(reopened).connected)
        assertEquals(1, exchanges)
        main { reopened.disconnect() }
        assertFalse(ready(reopened).connected)
        assertNull(store.restore().first)
        assertEquals("test-app", store.client(base.toString()))
    }

    @Test fun signOutDiscardsLateReads() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        store.save(Session(base, "public", "sample", null, Long.MAX_VALUE))
        val model = ImagoModel(app, store, OpenBook(Transport {
            arrived.countDown()
            release.await(5, TimeUnit.SECONDS)
            Reply(500, "")
        }))
        main { model.start(null) }
        assertTrue(ready(model).connected)
        main { model.load(false) }
        assertTrue(arrived.await(5, TimeUnit.SECONDS))
        main { model.disconnect() }
        release.countDown()
        val signedOut = ready(model)
        assertFalse(signedOut.connected)
        assertNull(signedOut.error)
        assertNull(store.restore().first)
    }

    @Test fun retryAccountKeepsTheFeedAndReportsLoadingSeparately() {
        val attempts = AtomicInteger()
        val pages = AtomicInteger()
        val release = CountDownLatch(1)
        store.save(Session(base, "public", "dummy", null, Long.MAX_VALUE))
        val model = ImagoModel(app, store, OpenBook(Transport {
            when (it.url.encodedPath) {
                "/rest/v1/me" -> if (attempts.incrementAndGet() == 1) Reply(503, "") else {
                    release.await(8, TimeUnit.SECONDS)
                    Reply(200, """{"myPerson":{"personId":"01900000-0000-7000-8000-000000000001",
                        "personUsername":"alex","personProfile":{}}}""")
                }
                POSTS -> { pages.incrementAndGet(); Reply(200, "[]") }
                else -> error("Unexpected request")
            }
        }))
        main { model.start(null) }
        ready(model)
        ui.setContent { MaterialTheme { Browse(model.screen.collectAsState().value, model) } }
        ui.waitUntil(5000) { pages.get() == 1 }
        ui.onNodeWithContentDescription("Account").performClick()
        ui.onNodeWithText("example.org").assertExists()
        ui.onNodeWithText("HTTP 503", substring = true).assertExists()
        try {
            ui.onNodeWithText("Riprova a caricare l’account").performClick()
            ui.onNodeWithText("Caricamento account…").assertExists()
        } finally { release.countDown() }
        ui.waitUntil(5000) { ui.onAllNodesWithText("alex").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, pages.get())
        assertEquals(2, attempts.get())
        store.clear()
    }

    @Test fun homeReadsIdentityAndSkipsTextOnlyPage() {
        val id = "01900000-0000-7000-8000-000000000001"
        val author = """{"personId":"$id","personUsername":"alex"}"""
        val text = """{"postId":"$id","postAuthor":$author,"postContent":"Solo testo",
            "postCW":false,"postMyInteractions":{"postLiked":false}}"""
        val visual = """{"postId":"01900000-0000-7000-8000-000000000002","postAuthor":$author,
            "postContent":"Riservato","postCW":true,"postCWText":"Seconda pagina",
            "postAttachments":[{"mediaId":"$id","mediaMimeType":"image/jpeg","mediaUrl":"https://example.org/a"}],
            "postMyInteractions":{"postLiked":false}}"""
        var pages = 0
        store.save(Session(base, "public", "sample", null, Long.MAX_VALUE))
        val model = ImagoModel(app, store, OpenBook(Transport {
            when (it.url.encodedPath) {
                "/rest/v1/me" -> Reply(200, """{"myPerson":{"personId":"$id","personUsername":"me",
                    "personProfile":{"personName":"Utente di prova"}}}""")
                POSTS -> if (++pages == 1) Reply(200, "[$text]",
                    "<$POSTS?after=$id&afterAt=2026-01-30T12:00:00Z&engine=timeline>; rel=next")
                else Reply(200, "[$visual]")
                else -> error("Unexpected endpoint")
            }
        }))
        main { model.start(null) }
        assertTrue(ready(model).connected)
        ui.setContent {
            MaterialTheme {
                Browse(model.screen.collectAsState().value, model)
            }
        }
        ui.waitUntil(8000) { ui.onAllNodesWithText("Seconda pagina").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Solo testo").assertDoesNotExist()
        ui.onNodeWithText("Riservato").assertDoesNotExist()
        ui.onNodeWithContentDescription("Account").performClick()
        ui.onNodeWithText("Utente di prova").assertExists()
        assertEquals(2, pages)
        store.clear()
    }

    @Test fun homeWaitsForScrollingBeforeLoadingNextPage() {
        val id = "01900000-0000-7000-8000-000000000001"
        val posts = (1..12).joinToString(prefix = "[", postfix = "]") { n ->
            """{"postId":"${id.dropLast(2)}${n.toString().padStart(2,'0')}","postContent":"Foto $n",
                "postAuthor":{"personId":"$id","personUsername":"alex"},"postCW":true,
                "postCWText":"Avviso $n","postMyInteractions":{"postLiked":false},
                "postAttachments":[{"mediaId":"$id","mediaMimeType":"image/jpeg","mediaUrl":"https://example.org/a"}]}"""
        }
        val pages = AtomicInteger()
        store.save(Session(base, "public", "dummy", null, Long.MAX_VALUE))
        val model = ImagoModel(app, store, OpenBook(Transport {
            when (it.url.encodedPath) {
                "/rest/v1/me" -> Reply(200, """{"myPerson":{"personId":"$id","personUsername":"me","personProfile":{}}}""")
                POSTS -> if (pages.incrementAndGet() == 1) Reply(200, posts,
                    "<$POSTS?after=$id&afterAt=2026-01-30T12:00:00Z&engine=timeline>; rel=next")
                else Reply(200, "[]")
                else -> error("Unexpected request")
            }
        }))
        main { model.start(null) }
        assertTrue(ready(model).connected)
        ui.setContent { MaterialTheme { Browse(model.screen.collectAsState().value, model) } }
        ui.waitUntil(5000) { ui.onAllNodesWithText("Avviso 1").fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        assertEquals(1, pages.get())
        ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToIndex(11)
        ui.waitUntil(5000) { pages.get() == 2 }
        store.clear()
    }

    @Test fun rejectedRefreshClearsExpiredSession() {
        store.save(Session(base, "public", "stale", "sample", 1))
        val model = ImagoModel(app, store, OpenBook(Transport {
            assertEquals("/oauth/token", it.url.encodedPath)
            Reply(400, """{"error":"invalid_grant"}""")
        }))
        main { model.start(null) }
        ready(model)
        main { model.load(false) }
        assertEquals(Problem.SESSION, ready(model).error)
        assertNull(store.restore().first)
    }
}
