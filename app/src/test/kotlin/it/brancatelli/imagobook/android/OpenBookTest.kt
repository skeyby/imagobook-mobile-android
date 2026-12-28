package it.brancatelli.imagobook.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import okhttp3.FormBody

class OpenBookTest {
    private val base = origin("https://social.example.org")
    private val session = Session(base, "public", "token", "previous", 0)
    private val after = "01900000-0000-7000-8000-000000000002"
    private val url = base.resolve("$POSTS?engine=timeline&after=$after&afterAt=2026-10-25T01%3A15%3A00.123456%2B02%3A00")!!
    private fun fixture(name: String) = javaClass.getResource("/fixtures/$name.json")!!.readText()
    private fun fails(problem: Problem, block: () -> Unit) {
        assertEquals(problem, assertThrows(Failure::class.java) { block() }.problem)
    }

    @Test fun hiddenDuplicateRedactsOldContentAndPreservesChildren() {
        val json = JSONObject(fixture("comment"))
        val normal = decodeComment(json, after)
        val child = normal.copy(id = after, parent = normal.id)
        val hidden = decodeComment(json.put("commentHidden", true).put("commentAttachments", JSONArray("[{}]")), after)
        val thread = Discussion(listOf(normal, child)).append(DiscussionPage(listOf(hidden, normal), null))
        assertEquals(listOf(hidden, child), thread.rows().map { it.comment })
        assertNull(thread.rows().last().parentName)
        assertTrue(hidden.hidden && hidden.content.isEmpty() && hidden.author.name.isEmpty() && hidden.uri == null)
    }

    @Test fun deletedReferenceAndCanonicalWarningReplaceStaleFeedData() {
        val json = JSONObject(fixture("post-created"))
        json.put("postAttachments", JSONArray().put(JSONObject().put("mediaId", after)
            .put("mediaMimeType", "image/avif").put("mediaUrl", "https://example.org/a")))
        val old = decodePost(json)
        val feed = Screen(posts = listOf(old.copy(sharedBy = old.author)))
        val person = json.getJSONObject("postAuthor")
        person.put("personStatus", "deleted")
        val fresh = decodePost(json.put("postCW", true).put("postCWText", JSONObject.NULL))
        assertTrue(fresh.author.deleted && fresh.author.name.isEmpty() && fresh.author.avatar == null)
        assertTrue(fresh.gated && fresh.warning == null)
        assertEquals(fresh.copy(sharedBy = old.author), feed.reconcile(old.id, fresh).posts.single())
        assertTrue(feed.reconcile(old.id, null).posts.isEmpty())
        assertEquals("future", author(person.put("personStatus", "future")).status)
    }

    @Test fun languageFollowsEachRequest() {
        var language = "fi"
        val seen = mutableListOf<String?>()
        val api = OpenBook(Transport {
            seen.add(it.header("Accept-Language"))
            Reply(200, if (it.url.encodedPath == POSTS) "[]" else fixture("post-created"))
        }.localized { language })
        api.page(session, null)
        language = "it"
        api.post(session, after)
        assertEquals(listOf("fi", "it"), seen)
    }

    @Test fun onlyHttpsOrigins() {
        assertEquals(base, origin(" social.example.org "))
        for (bad in listOf("http://x.test", "https://x.test/profile", "https://user@x.test",
            "https://x.test#frag", "https://x.test?next", "https://x.test/..", "file:///tmp"))
            fails(Problem.ORIGIN) { origin(bad) }
    }

    @Test fun rejectsIncompleteSchemesAndInvalidPorts() {
        for (bad in listOf("https", "HTTP", "https:", "http:", "HTTPS:/", "http:/", "https://",
            "https:/punk.kitchen", "http:80", "https:443", "https:///punk.kitchen")) {
            fails(Problem.ORIGIN) { origin(bad) }
        }
        for (host in listOf("punk.kitchen", "https://punk.kitchen", "[::1]", "https://[::1]")) {
            for (port in listOf("", "/", "0", "-1", "+443", "65536", "99999999999", "abc")) {
                fails(Problem.ORIGIN) { origin("$host:$port") }
            }
        }
    }

    @Test fun acceptsDomainsAndValidPortsWithOrWithoutHttps() {
        assertEquals("https://punk.kitchen/", origin(" punk.kitchen ").toString())
        assertEquals(origin("punk.kitchen"), origin("HTTPS://punk.kitchen:443/"))
        for (host in listOf("punk.kitchen", "https.example.org", "[::1]")) {
            for (port in listOf(1, 8443, 65535)) {
                assertEquals("https://$host:$port/", origin("$host:$port").toString())
                assertEquals(port, origin("https://$host:$port/").port)
            }
        }
    }

    @Test fun pkceAndCallback() {
        val login = Login(base, "public", "state", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", 0)
        val auth = OAuth.authorize(login)
        assertEquals("S256", auth.queryParameter("code_challenge_method"))
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", auth.queryParameter("code_challenge"))
        assertEquals(43, OAuth.nonce().length)
        assertNotEquals(OAuth.nonce(), OAuth.nonce())
        val valid = OAuth.REDIRECT + "?state=state&code=a%2Bb"
        assertEquals("a+b", OAuth.code(valid, login, 1))
        for (bad in listOf(valid + "&state=state", valid + "&code=other", valid + "#",
            valid.replace("oauth", "oauth:80"), valid.replace("state=state", "state=invalid&error=invalid_client"),
            valid.replace("/callback", "/other"))) fails(Problem.CALLBACK) { OAuth.code(bad, login, 1) }
        fails(Problem.CALLBACK) { OAuth.code(valid, login, 600001) }
        fails(Problem.CLIENT) { OAuth.code(OAuth.REDIRECT + "?state=state&error=invalid_client", login, 10) }
    }

    @Test fun refreshPreservesPreviousTokenUnlessRotated() {
        var rotation = ""
        val api = OpenBook(Transport { request ->
            assertNull(request.header("Authorization"))
            assertEquals("/oauth/token", request.url.encodedPath)
            val form = request.body as FormBody
            assertEquals(setOf("client_id", "refresh_token", "grant_type"), (0 until form.size).map(form::name).toSet())
            Reply(200, """{"access_token":"new","token_type":"Bearer","expires_in":120$rotation}""")
        }) { 2000L }
        val renewed = api.refresh(session)
        assertEquals("previous", renewed.refresh)
        assertEquals(122000L, renewed.expires)
        rotation = ",\"refresh_token\":\"rotated\""
        assertEquals("rotated", api.refresh(session).refresh)
        fails(Problem.SESSION) { OpenBook(Transport { Reply(400, """{"error":"invalid_grant"}""") }).refresh(session) }
    }

    @Test fun entryAndContinuationAreBoundToTimeline() {
        val api = OpenBook(Transport {
            assertEquals("Bearer token", it.header("Authorization"))
            assertEquals("timeline", it.url.queryParameter("engine"))
            Reply(200, fixture("posts-timeline"), """<$url>; rel="next"""")
        })
        val page = api.page(session, null)
        assertEquals(url, page.next)
        assertEquals("Alex Example", page.posts.single().author.name)
        assertEquals("Sam Example", page.posts.single().sharedBy?.name)
        val noRequests = OpenBook(Transport { error("Unexpected transport") })
        for (bad in listOf(url.newBuilder().host("other.test"), url.newBuilder().port(444),
            url.newBuilder().username("x"), url.newBuilder().encodedPath("/rest/v1/me"),
            url.newBuilder().addQueryParameter("engine","world"), url.newBuilder().setQueryParameter("engine","world"),
            url.newBuilder().addQueryParameter("limit","0"), url.newBuilder().removeAllQueryParameters("afterAt"),
            url.newBuilder().addQueryParameter("unknown","1"), url.newBuilder().fragment("next"))) {
            fails(Problem.CURSOR) { noRequests.page(session, bad.build()) }
        }
    }

    @Test fun accountComesFromMe() {
        val account = OpenBook(Transport {
            assertEquals("/rest/v1/me", it.url.encodedPath)
            Reply(200, """{"myPerson":${fixture("person")}}""")
        }).account(session)
        assertEquals("Alex Example", account.name)
        assertEquals("https://social.example.org/images/alex-avatar.png", account.avatar)
    }

    @Test fun mixedAttachmentsAndSensitiveVideo() {
        val data = JSONArray(fixture("posts-timeline"))
        val items = JSONArray()
        listOf("video/mp4","audio/wav","image/jpeg").forEachIndexed { index, type ->
            items.put(JSONObject().put("mediaId", after.dropLast(1) + index)
                .put("mediaUrl","https://example.org/f$index").put("mediaPreviewUrl","https://example.org/f$index")
                .put("mediaMimeType",type))
        }
        data.getJSONObject(0).put("postAttachments", items).put("postCW", true)
        val post = decodePosts(data.toString()).single()
        assertTrue(post.gated)
        assertNull(post.visuals.first().safePreview)
        val video = post.visuals.first()
        assertNull(video.copy(preview = video.url + "#t=1").safePreview)
        assertNull(video.copy(url = video.url + "#t=1").safePreview)
        assertEquals(video.url + "?poster", video.copy(preview = video.url + "?poster").safePreview)
        assertEquals(3, post.attachments.size)
        assertEquals(listOf("video/mp4","image/jpeg"), post.visuals.map { it.mime })
    }

    @Test fun skipInvisiblePagesAndStopOnRepeatedCursor() {
        val plain = decodePosts(fixture("posts-timeline")).single()
        val visual = plain.copy(id = "next", attachments = listOf(Media("id","https://example.org/a",
            null,"image/jpeg",null,null,null)))
        var calls = 0
        val timeline = Timeline()
        val result = timeline.load { cursor ->
            calls++
            if (cursor == null) Page(listOf(plain), url)
            else Page(listOf(visual, visual), url.newBuilder().addQueryParameter("limit","20").build())
        }
        assertEquals(listOf(visual), result)
        assertEquals(2, calls)
        assertTrue(timeline.finished)
        assertTrue(timeline.load { error("Must stop") }.isEmpty())
    }

    @Test fun retryResumesFromFailedCursorAndEmptyPageStops() {
        val timeline = Timeline()
        fails(Problem.NETWORK) {
            timeline.load {
                if (it != null) throw Failure(Problem.NETWORK)
                Page(decodePosts(fixture("posts-timeline")), url)
            }
        }
        timeline.load { assertEquals(url, it); Page(emptyList(), url) }
        assertTrue(timeline.finished)
    }
}
