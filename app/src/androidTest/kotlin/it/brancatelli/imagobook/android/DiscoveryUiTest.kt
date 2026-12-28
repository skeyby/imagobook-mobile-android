package it.brancatelli.imagobook.android

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.*
import org.junit.Assert.*

class DiscoveryUiTest {
    @get:Rule val ui = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val store = SessionStore(app, "discovery-test")
    private val person = "01900000-0000-7000-8000-000000000001"
    private val post = "01900000-0000-7000-8000-000000000002"
    private val caption = "Foto #Lago di @bea@example.org"
    private val author = """{"personId":"$person","personUsername":"bea","personDomain":"example.org","personName":"Bea"}"""
    private val entry = """{"postId":"$post","postAuthor":$author,"postContent":"$caption","postCW":false,
        "postAttachments":[{"mediaId":"$post","mediaMimeType":"video/mp4","mediaUrl":"invalid"}],
        "postMyInteractions":{"postLiked":false}}"""
    private val writes = CopyOnWriteArrayList<String>()
    @Volatile private var status = "none"
    @Volatile private var inactive = false
    @Volatile private var approval = false
    private val reads = CopyOnWriteArrayList<String>()
    @Volatile private var uncertain = false
    @Volatile private var unsupported = false

    @Before fun start() {
        store.save(Session(origin("https://example.org"), "public", "dummy", null, Long.MAX_VALUE))
        val api = OpenBook(Transport { request ->
            if (request.method == "GET") reads.add(request.url.encodedPath)
            when (val path = request.url.encodedPath) {
                "/rest/v1/me/blocks" -> Reply(200, "[]")
                "/rest/v1/persons/$person/block" -> {
                    if (request.method != "GET") writes.add(request.method)
                    Reply(200, """{"blocking":${request.method == "PUT"},"blockedBy":false}""")
                }
                "/rest/v1/me" -> Reply(200, """{"myPerson":{"personId":"$post","personUsername":"me","personProfile":{}}}""")
                POSTS -> Reply(200, "[$entry]")
                "$POSTS/$post" -> Reply(200, entry)
                "$POSTS/$post/comments" -> Reply(200, "[]")
                "/rest/v1/search" -> Reply(200, """{"profiles":[$author]}""")
                "/rest/v1/persons/$person" -> Reply(200, """{"personId":"$person","personUsername":"bea",
                    "personType":"person","personStatus":"${if (inactive) "inactive" else "active"}",
                    "personAttributes":{"personSuspended":false,"personFollowApproval":$approval},
                    "personDomain":"example.org","personProfile":{"personName":"Bea","personSummary":"#Lago"}}""")
                "/rest/v1/persons/$person/posts", "/rest/v1/hashtags/lago/posts" -> Reply(200, "[]")
                "/rest/v1/persons/$person/follow", "/rest/v1/hashtags/lago/follow" -> {
                    if (unsupported) return@Transport Reply(404, "")
                    if (request.method != "GET") writes.add(request.method)
                    when (request.method) {
                        "PUT" -> {
                            status = if ("hashtags" in path) "accepted" else "pending"
                            if (uncertain) return@Transport Reply(503, "")
                        }
                        "DELETE" -> { status = "none"; return@Transport Reply(204, "") }
                    }
                    Reply(200, """{"followStatus":"$status"}""")
                }
                else -> error("Unexpected request")
            }
        })
        val model = ImagoModel(app, store, api)
        InstrumentationRegistry.getInstrumentation().runOnMainSync { model.start(null) }
        ui.setContent {
            val state = model.screen.collectAsState().value
            if (state.connected) MaterialTheme { Browse(state, model) }
        }
        waitFor(caption)
    }

    @After fun finish() { store.clear() }

    private fun waitFor(label: String) {
        ui.waitUntil(8000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitForAction(label: String) {
        ui.waitUntil(8000) { ui.onAllNodesWithContentDescription(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(word: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        val node = ui.onNodeWithText(caption, useUnmergedTree = true)
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val point = layouts.single().getBoundingBox(caption.indexOf(word) + 2).center
        node.performTouchInput { click(point) }
    }

    @Test fun hashtagInPreviewFollowsAndConfirmsRemoval() {
        tap("#Lago")
        waitFor("Nessuna foto o video per #lago.")
        waitForAction("Segui")
        val follow = ui.onNodeWithContentDescription("Segui").assertWidthIsEqualTo(52.dp).getUnclippedBoundsInRoot()
        val share = ui.onNodeWithContentDescription("Condividi hashtag").assertWidthIsEqualTo(52.dp).getUnclippedBoundsInRoot()
        assertEquals(follow.bottom.value, share.bottom.value, 1f)
        assertEquals(128f, (share.left - follow.right).value, 1f)
        ui.onNodeWithContentDescription("Segui").performClick()
        waitForAction("Smetti di seguire")
        ui.onNodeWithContentDescription("Smetti di seguire").performClick()
        ui.onNodeWithText("Annulla").performClick()
        assertEquals(listOf("PUT"), writes.toList())
        ui.onNodeWithContentDescription("Smetti di seguire").performClick()
        ui.onNode(hasText("Smetti di seguire") and hasAnyAncestor(isDialog())).performClick()
        waitForAction("Segui")
        assertEquals(listOf("PUT","DELETE"), writes.toList())
        ui.onNodeWithContentDescription("Indietro").performClick()
        waitFor(caption)
        tap("Foto")
        waitFor("Nessun commento disponibile.")
    }

    @Test fun profileActionsGroupSharingAndConfirmedBlock() {
        tap("@bea")
        waitForAction("Azioni account")
        ui.onNodeWithText("Blocca account").assertDoesNotExist()
        ui.waitForIdle()
        snapshot("bea-profile")
        ui.onNodeWithContentDescription("Azioni account").performClick()
        ui.onNodeWithText("Condividi su OpenBook").assertHasClickAction()
        ui.onNodeWithText("Condividi all’esterno").assertHasClickAction()
        ui.waitForIdle()
        snapshot("bea-actions")
        ui.onNodeWithText("Blocca Bea").performClick()
        assertTrue(writes.isEmpty())
        ui.onNode(hasText("Blocca account") and hasClickAction()).performClick()
        waitFor("Account bloccato")
        ui.onNodeWithText("Chiudi").performClick()
        ui.onNodeWithContentDescription("Azioni account").performClick()
        ui.onNodeWithText("Condividi su OpenBook").assertDoesNotExist()
        ui.onNodeWithText("Condividi all’esterno").assertDoesNotExist()
        ui.onNodeWithText("Sblocca Bea").assertHasClickAction()
        assertEquals(listOf("PUT"), writes.toList())
    }

    @Test fun inactivePersonCanOnlyRefreshStatusOrRemoveExistingFollow() {
        inactive = true
        tap("@bea")
        waitForAction("Follow non disponibile")
        ui.onNodeWithContentDescription("Condividi profilo").assertHasClickAction()
        ui.onNodeWithContentDescription("Follow non disponibile").performClick()
        ui.onNodeWithText("Segui").assertDoesNotExist()
        val before = reads.size
        status = "accepted"
        ui.onNodeWithText("Aggiorna stato").performClick()
        waitForAction("Smetti di seguire")
        assertEquals(listOf("/rest/v1/persons/$person/follow"), reads.drop(before))
        ui.onNodeWithContentDescription("Smetti di seguire").performClick()
        ui.onNodeWithText("Smetti di seguire").performClick()
        ui.onNodeWithText("Annulla").performClick()
        assertTrue(writes.isEmpty())
    }

    @Test fun mentionOpensExactProfileAndFailedFollowIsReadBeforeWithdrawal() {
        approval = true
        tap("@bea")
        waitFor("@bea@example.org")
        waitForAction("Richiedi di seguire")
        ui.onNodeWithContentDescription("Azioni account").assertHasClickAction()
        uncertain = true
        ui.onNodeWithContentDescription("Richiedi di seguire").performClick()
        waitForAction("Verifica stato")
        ui.onNodeWithContentDescription("Verifica stato").performClick()
        waitForAction("Richiesta inviata")
        assertEquals(listOf("PUT"), writes.toList())
        ui.onNodeWithContentDescription("Richiesta inviata").performClick()
        ui.onNodeWithText("Ritira richiesta").performClick()
        ui.onNode(hasText("Ritira richiesta") and hasAnyAncestor(isDialog())).performClick()
        waitForAction("Richiedi di seguire")
        assertEquals(listOf("PUT","DELETE"), writes.toList())
    }

    @Test fun unavailableFollowDoesNotHideTheTagFeed() {
        unsupported = true
        tap("#Lago")
        waitFor("Nessuna foto o video per #lago.")
        ui.waitUntil(8000) { ui.onAllNodesWithText("HTTP 404", substring = true).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Segui").assertDoesNotExist()
        ui.onNodeWithContentDescription("Follow non disponibile").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Condividi hashtag").assertExists()
        assertTrue(writes.isEmpty())
    }
}
