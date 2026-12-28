package it.brancatelli.imagobook.android

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.style.TextDecoration
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiscoveryTest {
    @Test fun paragraphGapsAreDistinctFromLineBreaks() {
        val source = "Prima\nseconda  \nterza\n\n#Helsinki"
        val rendered = markdown(source, Color.Blue, false) {}
        assertEquals("Prima\nseconda\nterza\n\n#Helsinki", rendered.text)
        assertEquals(1, rendered.getLinkAnnotations(0, rendered.length).size)
    }

    private val base = origin("example.org")
    private val session = Session(base, "public", "token", null, Long.MAX_VALUE)
    private val id = "01900000-0000-7000-8000-000000000001"
    private val person = FollowTarget.Person(id)
    private val tag = SocialLink.Tag("città")
    private val hashtag = FollowTarget.Hashtag(tag)
    private fun fixture(name: String) = javaClass.getResource("/fixtures/$name.json")!!.readText()

    @Test fun socialNavigationUsesRenderedRangesAndPreservesOrdinaryLinks() {
        val source = "👋 (**@Élea_2**@Social.Example), #Fotografía_2 [#Remote](https://example.org/tag) " +
            "[Leggi #test](https://example.org/article) [@linked@example.org](https://example.org/u) " +
            "![#alt](https://example.org/img) `#code` https://example.org/?q=#query " +
            "https://example.org/@path@example.org www.example.org/#path #ok\n\n```\n#block\n```"
        for (preview in listOf(true, false)) {
            val destinations = mutableListOf<SocialLink>()
            val rendered = markdown(source, Color.Black, preview) { destinations.add(it) }
            val links = rendered.getLinkAnnotations(0, rendered.length)
            for (range in links) {
                val styles = range.item.styles!!
                assertEquals(Color.Black, styles.style!!.color)
                assertEquals(TextDecoration.None, styles.style!!.textDecoration)
                assertNotNull(styles.pressedStyle)
                assertNotNull(styles.focusedStyle)
            }
            for (link in links.map { it.item }.filterIsInstance<LinkAnnotation.Clickable>()) {
                link.linkInteractionListener!!.onClick(link)
            }
            assertEquals(listOf(SocialLink.Mention("Élea_2", "Social.Example"), SocialLink.Tag("fotografía_2"),
                SocialLink.Tag("remote"), SocialLink.Tag("ok")), destinations)
            assertEquals(if (preview) 0 else 3, links.count { it.item is LinkAnnotation.Url })
        }
    }

    @Test fun contactLinksAreExplicitAndOnlyActiveInFullText() {
        val source = "[Scrivi](MAILTO:alex+foto@example.org?subject=Un%20viaggio) " +
            "[Chiama](tel:+39-06-1234567) [vuoto](mailto:?subject=Test) [no](tel://host/123) " +
            "[no](tel:%2A123%23) [no](mailto:alex@example.org%0A) [no](sms:1234) " +
            "[no](mailto://name@host) [no](tel:+) [no](tel:123,456) `[codice](tel:123)`"
        for (preview in listOf(true, false)) {
            val text = markdown(source, Color.Black, preview, "https://example.org/post") {}
            val links = text.getLinkAnnotations(0, text.length).map { (it.item as LinkAnnotation.Url).url }
            val expected = listOf("mailto:alex+foto@example.org?subject=Un%20viaggio", "tel:+39-06-1234567")
            assertEquals(if (preview) emptyList() else expected, links)
        }
    }

    @Test fun relativeLinksUseTheContentOriginAndKeepUnsafeDestinationsInert() {
        val source = "[leggi](../articolo) ![foto](img.jpg) [#Lago](/tags/lago) " +
            "[no](javascript:alert) [no](//user:password@other.example/) [no](http://other.example)"
        val base = "https://remote.example/posts/123"
        val rendered = markdown(source, Color.Black, false, base) {}
        val links = rendered.getLinkAnnotations(0, rendered.length).map { it.item }
        assertEquals(listOf("https://remote.example/articolo", "https://remote.example/posts/img.jpg"),
            links.filterIsInstance<LinkAnnotation.Url>().map { it.url })
        assertEquals(1, links.filterIsInstance<LinkAnnotation.Clickable>().size)
        val preview = markdown(source, Color.Black, true, base) {}
        assertTrue(preview.getLinkAnnotations(0, preview.length).single().item is LinkAnnotation.Clickable)
        for (invalid in listOf(null, "https://name@host.example/post", "file:///example")) {
            val text = markdown("[no](../page)", Color.Black, false, invalid) {}
            assertTrue(text.getLinkAnnotations(0, text.length).isEmpty())
        }
    }

    @Test fun malformedHandlesAndHashtagsStayPlain() {
        val text = "a@b.org @short @extra@example.org@tail @double@example..org @u@site:8080 " +
            "x#tag /#path ##two #"+ "a".repeat(101) + " ( @valid@site.org. ) #Città"
        assertEquals(listOf(SocialLink.Mention("valid", "site.org"), tag), socialLinks(text).map { it.second }.toList())
        for (bad in listOf("", "a/b", "../me", "tag?query", "x".repeat(101)))
            assertThrows(IllegalArgumentException::class.java) { SocialLink.Tag(bad) }
    }

    @Test fun mentionRequiresUniqueIdAndMatchingCanonicalProfile() {
        val mention = SocialLink.Mention("Alex", "SOCIAL.example")
        val response = JSONObject(fixture("profile-search"))
        var profile = JSONObject(fixture("person")).put("personId", id).put("personDomain", "social.example")
        var requests = 0
        var query = mention
        val api = OpenBook(Transport {
            assertEquals("Bearer token", it.header("Authorization"))
            when (it.url.encodedPath) {
                "/rest/v1/search" -> {
                    assertEquals(query.handle, it.url.queryParameter("q"))
                    assertEquals("profile", it.url.queryParameter("type"))
                    Reply(200, response.toString())
                }
                "/rest/v1/persons/$id" -> { requests++; Reply(200, profile.toString()) }
                else -> error("Unexpected API call")
            }
        })
        assertEquals(id, api.resolve(session, mention).author.id)
        profile = profile.put("personDomain", "other.example")
        assertThrows(Failure::class.java) { api.resolve(session, mention) }
        query = mention.copy(domain = "other.example")
        assertThrows(Failure::class.java) { api.resolve(session, query) }
        query = mention
        response.getJSONArray("profiles").put(JSONObject(profile.toString())
            .put("personDomain", "social.example").put("personId", id.dropLast(1) + "2"))
        assertThrows(Failure::class.java) { api.resolve(session, mention) }
        assertEquals(2, requests)
    }

    @Test fun tagPaginationRequiresPublicationOrderAndOnlyAfter() {
        val source = Source.Hashtag(tag)
        val next = base.resolve("/rest/v1/hashtags/citt%C3%A0/posts?after=$id&sort=postPublishedAt&direction=desc")!!
        var calls = 0
        val api = OpenBook(Transport {
            calls++
            assertEquals(next.encodedPath, it.url.encodedPath)
            assertNull(it.url.queryParameter("engine"))
            assertNull(it.url.queryParameter("afterAt"))
            assertEquals("postPublishedAt", it.url.queryParameter("sort"))
            Reply(200, fixture("hashtag-posts"), "<$next>; rel=next")
        })
        val timeline = Timeline()
        assertTrue(timeline.load { api.page(session, it, source) }.isEmpty())
        assertTrue(timeline.finished)
        assertEquals(2, calls)
        for (bad in listOf(next.newBuilder().addQueryParameter("engine","timeline"),
            next.newBuilder().addQueryParameter("afterAt","2026-01-01T10:00:00Z"),
            next.newBuilder().setQueryParameter("sort", "postTimelineAt"),
            next.newBuilder().host("other.test"), next.newBuilder().encodedPath("/rest/v1/hashtags/other/posts"))) {
            assertThrows(Failure::class.java) { api.page(session, bad.build(), source) }
        }
        assertEquals(2, calls)
    }

    @Test fun changedPersonStatePreventsWithdrawalAndResubmission() {
        for (expected in listOf(FollowStatus.NONE, FollowStatus.PENDING)) {
            val api = OpenBook(Transport {
                assertEquals("GET", it.method)
                assertEquals("/rest/v1/persons/$id/follow", it.url.encodedPath)
                Reply(200, """{"followStatus":"accepted"}""")
            })
            assertEquals(FollowState(FollowStatus.ACCEPTED, issue = FollowIssue.CHANGED),
                api.updateFollow(session, person, expected))
        }
    }

    @Test fun tagFollowAcceptsOnlyDocumentedStatesAndEmptyDelete() {
        var following = false
        val api = OpenBook(Transport {
            assertEquals("Bearer token", it.header("Authorization"))
            assertEquals("/rest/v1/hashtags/citt%C3%A0/follow", it.url.encodedPath)
            if (it.method != "GET") assertEquals(0L, it.body!!.contentLength())
            when (it.method) {
                "GET" -> Reply(200, fixture(if (following) "hashtag-follow-accepted" else "hashtag-follow-none"))
                "PUT" -> { following = true; Reply(201, fixture("hashtag-follow-accepted")) }
                "DELETE" -> { following = false; Reply(204, "") }
                else -> error("Unexpected method")
            }
        })
        assertEquals(FollowStatus.ACCEPTED, api.updateFollow(session, hashtag, FollowStatus.NONE).status)
        assertEquals(FollowStatus.NONE, api.updateFollow(session, hashtag, FollowStatus.ACCEPTED).status)
        val pending = OpenBook(Transport { Reply(200, """{"followStatus":"pending"}""") })
        assertThrows(Failure::class.java) { pending.follow(session, hashtag) }
        assertEquals(FollowStatus.PENDING, pending.follow(session, person, FollowAction.REQUEST))
        for (reply in listOf(Reply(404, ""), Reply(200, fixture("hashtag-follow-none")), Reply(204, ""))) {
            assertThrows(Failure::class.java) { OpenBook(Transport { reply }).follow(session, hashtag, FollowAction.REQUEST) }
        }
        assertThrows(Failure::class.java) { OpenBook(Transport { Reply(404, "") }).follow(session, person, FollowAction.REMOVE) }
    }
}
