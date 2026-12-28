package it.brancatelli.imagobook.android

import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class InteractionsTest {
    private val session = Session(origin("example.org"), "client", "sample", null, Long.MAX_VALUE)
    private val self = "01900000-0000-7000-8000-000000000001"
    private val id = "01900000-0000-7000-8000-000000000002"
    private fun fixture(name: String) = javaClass.getResource("/fixtures/$name.json")!!.readText()

    @Test fun createdCommentEvenWithUnreadableBodyAndNoReplay() {
        var calls = 0
        val api = OpenBook(Transport {
            assertEquals("$POSTS/$id/comments", it.url.encodedPath)
            val json = JSONObject(Buffer().apply { it.body!!.writeTo(this) }.readUtf8())
            assertEquals(1, json.length())
            assertEquals("**Hi**", json.getString("commentContent"))
            when (++calls) {
                1 -> Reply(201, "broken")
                2 -> Reply(201, fixture("comment"))
                else -> throw java.io.IOException()
            }
        })
        assertNull(api.comment(session, id, "**Hi**"))
        val created = api.comment(session, id, "**Hi**")!!
        val discussion = Discussion().created(created)
        assertTrue(discussion.comments.isEmpty())
        assertEquals(listOf(created), discussion.append(DiscussionPage(listOf(created), null)).comments)
        assertThrows(WriteUnconfirmed::class.java) { api.comment(session, id, "**Hi**") }
        assertEquals(3, calls)
    }

    @Test fun privateShareOnlySendsOneReference() {
        val api = OpenBook(Transport {
            assertEquals("/rest/v1/persons/$id/messages", it.url.encodedPath)
            val json = JSONObject(Buffer().apply { it.body!!.writeTo(this) }.readUtf8())
            assertEquals(1, json.length())
            val ref = json.getJSONObject("messageShare")
            assertEquals(2, ref.length())
            assertEquals("hashtag", ref.getString("shareType"))
            assertEquals("summer", ref.getString("hashtagName"))
            Reply(201, "")
        })
        val item = SharedItem("hashtag", "summer", "#summer", null)
        api.sendShare(session, id, self, item, " ")
        assertThrows(IllegalArgumentException::class.java) { api.sendShare(session, self, self, item, "") }
        assertEquals(id, SharedItem("post", id, "", null).reference().getString("postId"))
        assertEquals(id, SharedItem("person", id, "", null).reference().getString("personId"))
    }

    @Test fun searchExcludesSelfInactiveAndDuplicates() {
        val root = JSONObject(fixture("profile-search"))
        val rows = root.getJSONArray("profiles")
        val duplicate = rows.getJSONObject(0)
        rows.put(duplicate).put(JSONObject(duplicate.toString()).put("personId", id).put("personStatus", "inactive"))
        val api = OpenBook(Transport { Reply(200, root.toString()) })
        assertTrue(api.recipients(session, "al", self).isEmpty())
        assertEquals(self, api.recipients(session, "al", id).single().author.id)
    }

    @Test fun boostAndRestrictedWithdrawalUseDifferentVerbs() {
        val post = decodePost(JSONObject(fixture("post-created"))).copy(visibility = "public", directBoost = false)
        val api = OpenBook(Transport {
            assertEquals("$POSTS/$id/announce", it.url.encodedPath)
            assertEquals(0L, it.body!!.contentLength())
            if (it.method == "PUT") Reply(201, "") else Reply(404, "")
        })
        api.boost(session, post)
        assertEquals(404, assertThrows(Failure::class.java) {
            api.boost(session, post.copy(visibility = "private", directBoost = true))
        }.status)
    }
}
