package it.brancatelli.imagobook.android

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SocialTest {
    private val base = origin("https://social.example.org")
    private val session = Session(base, "public", "token", null, Long.MAX_VALUE)
    private val personId = "2f8c1653-5b14-4f82-a5b9-921e50fa4267"
    private val postId = "01900000-0000-7000-8000-000000000002"
    private val cursor = "01900000-0000-7000-8000-000000000004"
    private val profilePage = base.resolve("/rest/v1/persons/$personId/posts?after=$cursor&afterAt=2026-10-25T01%3A15%3A00.123456%2B02%3A00")!!
    private val commentsPage = base.resolve("$POSTS/$postId/comments?limit=20&direction=asc&after=$cursor")!!
    private fun fixture(name: String) = javaClass.getResource("/fixtures/$name.json")!!.readText()
    private fun post(liked: Boolean): String {
        val json = JSONArray(fixture("posts-timeline")).getJSONObject(0)
        json.getJSONObject("postMyInteractions").put("postLiked", liked)
        json.remove("postAnnounce")
        return json.toString()
    }

    @Test fun likesRequireDocumentedStatusAndReadServerCount() {
        for ((target, status) in listOf(true to 201, true to 204, false to 204)) {
            val requests = mutableListOf<String>()
            val api = OpenBook(Transport {
                requests += it.method + " " + it.url.encodedPath
                assertEquals("Bearer token", it.header("Authorization"))
                assertEquals("application/json, application/problem+json", it.header("Accept"))
                if (it.method == "GET") Reply(200, post(target)) else {
                    assertEquals(0L, it.body?.contentLength())
                    Reply(status, "")
                }
            })
            assertEquals(Reaction(target, 3), api.react(session, postId, Reaction(!target, 50), false))
            assertEquals(listOf((if (target) "PUT" else "DELETE") + " $POSTS/$postId/like", "GET $POSTS/$postId"), requests)
        }
    }

    @Test fun rejectionDoesNotInventSuccess() {
        val before = Reaction(true, 3)
        for (status in listOf(403, 404, 429)) {
            val api = OpenBook(Transport { Reply(status, "") })
            assertEquals(before.copy(issue = LikeIssue.REJECTED, status = status),
                api.react(session, postId, before, false))
            assertEquals(status, assertThrows(Failure::class.java) { api.post(session, postId) }.status)
        }
    }

    @Test fun failedVerificationReportsLatestReadAndNeverRepeatsTheWrite() {
        val requests = mutableListOf<String>()
        val api = OpenBook(Transport {
            requests += it.method
            when (requests.size) {
                1 -> Reply(408, "")
                2 -> Reply(429, "")
                else -> Reply(200, post(true))
            }
        })
        val unknown = api.react(session, postId, Reaction(false, 2), false)
        assertEquals(408, unknown.status)
        val limited = api.react(session, postId, unknown, true)
        assertEquals(LikeIssue.UNCERTAIN, limited.issue)
        assertEquals(429, limited.status)
        assertEquals(Reaction(true, 3), api.react(session, postId, limited, false))
        assertEquals(listOf("PUT", "GET", "GET"), requests)
    }

    @Test fun uncertainOrUnreconciledLikeRecoversByReadingOnly() {
        for (writeSucceeded in listOf(true, false)) {
            var writes = 0
            var recovering = false
            val api = OpenBook(Transport {
                if (it.method != "GET") {
                    writes++
                    if (!writeSucceeded) throw IOException()
                    Reply(201, "")
                } else if (!recovering) Reply(503, "") else Reply(200, post(true))
            })
            val failed = api.react(session, postId, Reaction(false, 2), false)
            assertEquals(writeSucceeded, failed.liked)
            assertEquals(if (writeSucceeded) 503 else null, failed.status)
            assertNull(failed.count)
            assertTrue(failed.mustRead)
            recovering = true
            assertEquals(Reaction(true, 3), api.react(session, postId, failed, false))
            assertEquals(1, writes)
        }
    }

    @Test fun followAvailabilityUsesBothStatusAndSuspension() {
        val person = JSONObject(fixture("person"))
        val attributes = person.getJSONObject("personAttributes")
        val api = OpenBook(Transport { Reply(200, person.toString()) })
        attributes.put("personFollowApproval", true)
        assertTrue(api.profile(session, personId).requiresApproval)
        assertTrue(api.profile(session, personId).canRequest)
        attributes.put("personSuspended", true)
        assertFalse(api.profile(session, personId).canRequest)
        attributes.put("personSuspended", false)
        person.put("personStatus", "inactive")
        assertFalse(api.profile(session, personId).canRequest)
    }

    @Test fun identitiesAndCommentOwnerAreChecked() {
        val api = OpenBook(Transport {
            when {
                it.url.encodedPath.endsWith("/comments") -> Reply(200, fixture("comments-page"))
                it.url.encodedPath.startsWith("$POSTS/") -> Reply(200, post(true))
                else -> Reply(200, fixture("person"))
            }
        })
        assertEquals("@alex@social.example.org", api.profile(session, personId).handle)
        assertThrows(Failure::class.java) { api.profile(session, cursor) }
        assertThrows(Failure::class.java) { api.post(session, cursor) }
        assertThrows(Failure::class.java) { api.comments(session, cursor, null) }
        assertEquals(cursor, api.comments(session, postId, null).comments.single().id)
    }

    @Test fun profileAndCommentCursorsCannotCrossSources() {
        val api = OpenBook(Transport { error("Untrusted continuation reached transport") })
        for (bad in listOf(profilePage.newBuilder().addQueryParameter("engine","timeline"),
            profilePage.newBuilder().addQueryParameter("limit","20"),
            profilePage.newBuilder().removeAllQueryParameters("afterAt"),
            profilePage.newBuilder().host("other.test"))) {
            assertThrows(Failure::class.java) { api.page(session, bad.build(), Source.Person(personId)) }
        }
        assertThrows(Failure::class.java) { api.page(session, profilePage, Source.Person(cursor)) }
        assertThrows(Failure::class.java) { api.comments(session, postId, profilePage) }
        assertThrows(Failure::class.java) { api.comments(session, cursor, commentsPage) }
        assertThrows(Failure::class.java) {
            api.comments(session, postId, commentsPage.newBuilder().addQueryParameter("afterAt","1").build())
        }
        val profile = OpenBook(Transport {
            assertEquals(setOf("sort", "direction"), it.url.queryParameterNames)
            Reply(200, fixture("person-posts"), "<$profilePage>; rel=next")
        }).page(session, null, Source.Person(personId))
        assertEquals(profilePage, profile.next)
        assertEquals("Alex Example", profile.posts.single().author.name)
    }

    @Test fun threadsKeepOrphansAndCyclesAndReconnectLateParents() {
        val author = Author("a", "Alex", null, null)
        fun comment(id: String, parent: String?) = Comment(id, parent, author, id)
        val first = Discussion().append(DiscussionPage(listOf(comment("b","a"), comment("c","b")), commentsPage))
        assertTrue(first.rows().first().missingParent)
        val all = first.append(DiscussionPage(listOf(comment("a",null), comment("c","b"),
            comment("x","y"), comment("y","x")), commentsPage))
        assertTrue(all.finished)
        assertEquals(listOf("a","b","c","x","y"), all.rows().map { it.comment.id })
        assertEquals(listOf(0,1,2), all.rows().take(3).map { it.depth })
        assertTrue(all.rows()[3].missingParent)
    }

    @Test fun deepRepliesIdentifyTheImmediateParentAfterPagination() {
        val chain = (0..5).map { index ->
            val author = Author("a$index", "Autore $index", null, null)
            Comment("$index", if (index == 0) null else "${index - 1}", author, "Risposta")
        }
        val first = Discussion().append(DiscussionPage(chain.takeLast(2), commentsPage))
        assertTrue(first.rows().first().missingParent)
        val rows = first.append(DiscussionPage(chain.take(4), null)).rows()
        assertEquals(4, rows[4].depth)
        assertEquals("Autore 3", rows[4].parentName)
        assertEquals("Autore 4", rows[5].parentName)
        assertEquals(first.rows().last().key, rows[5].key)
    }

    @Test fun detailKeepsShareButRejectsConsentForChangedContent() {
        val source = decodePosts(fixture("posts-timeline")).single().copy(gated = true)
        val detail = Detail(source, "m")
        assertFalse(detail.readable)
        val canonical = source.copy(sharedBy = null, liked = true)
        assertEquals(source.sharedBy, detail.loaded(canonical).post?.sharedBy)
        assertTrue(detail.loaded(canonical).readable)
        assertFalse(detail.loaded(canonical.copy(content = "new")).readable)
        assertFalse(detail.loaded(canonical.copy(warning = "new")).readable)
        assertFalse(detail.loaded(canonical.copy(attachments = listOf(Media("m", "u", null, "image/jpeg", null, null, null)))).readable)
    }
}
