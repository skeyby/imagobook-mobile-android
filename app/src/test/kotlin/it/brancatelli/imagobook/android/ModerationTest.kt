package it.brancatelli.imagobook.android

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import okio.Buffer

class ModerationTest {
    private val session = Session(origin("example.org"), "client", "sample", null, Long.MAX_VALUE)
    private val id = "01900000-0000-7000-8000-000000000001"
    private val other = "01900000-0000-7000-8000-000000000002"

    @Test fun profileActionsRequireAnEligibleTargetButAlwaysAllowRemovingAnExistingBlock() {
        val viewer = Author(id, "Me", null, "person", "active", "@me@example.org")
        val person = viewer.copy(id = other)
        val bot = person.copy(type = "application", handle = "@bot@EXAMPLE.org")
        assertFalse(person.canManageBlock(null, false))
        assertFalse(viewer.canManageBlock(viewer, false))
        assertTrue(person.canManageBlock(viewer, false))
        assertFalse(bot.canManageBlock(viewer, false))
        assertTrue(bot.copy(handle = "@bot@remote.example").canManageBlock(viewer, false))
        assertFalse(person.copy(status = "inactive").canManageBlock(viewer, false))
        assertTrue(person.copy(status = "inactive").canManageBlock(viewer, true))
    }

    @Test fun verifyBothDirectionsAndRejectContradictoryOrMissingState() {
        val api = OpenBook(Transport {
            assertEquals("/rest/v1/persons/$id/block", it.url.encodedPath)
            Reply(200, """{"blocking":false,"blockedBy":true}""")
        })
        assertTrue(api.blockStatus(session, id, false).restricted)
        assertThrows(Failure::class.java) { api.blockStatus(session, id, true) }
        assertThrows(Failure::class.java) { OpenBook(Transport { Reply(404, "") }).blockStatus(session, id, false) }
    }

    @Test fun olderRowsCannotExposeBlockedPeople() {
        val blocked = Author(id, "X", null, null)
        val author = blocked.copy(id = other)
        val post = Post(id, author, "", false, null, emptyList(), false, null)
        val comment = Comment(id, null, blocked, "hidden")
        val response = comment.copy(id = other, author = author, parent = id)
        val detail = Detail(post, "", post, discussion = Discussion(listOf(comment, response)))
        val screen = Screen(posts = listOf(post.copy(sharedBy = blocked), post.copy(author = blocked), post), detail = detail)
        val result = screen.withRestrictions(setOf(id))
        assertEquals(listOf(post), result.posts)
        val rows = result.detail!!.discussion.rows()
        assertTrue(rows.first().comment.hidden)
        assertEquals(1, rows.last().depth)
        assertNull(rows.last().parentName)
    }

    @Test fun continuationIsBoundToBlockedPeopleAndLastId() {
        var count = 0
        val api = OpenBook(Transport {
            count++
            Reply(200, """[{"personId":"$id","personUsername":"abc"}]""",
                "</rest/v1/me/blocks?limit=20&after=$id>; rel=next")
        })
        val next = api.blocks(session, null).next!!
        assertThrows(Failure::class.java) { api.blocks(session, next.newBuilder().host("other.org").build()) }
        assertThrows(Failure::class.java) { api.blocks(session, next.newBuilder().encodedPath(POSTS).build()) }
        assertEquals(1, count)
    }

    @Test fun reportPayloadAndInstanceContact() {
        val api = OpenBook(Transport {
            if (it.method == "GET") Reply(200, javaClass.getResource("/fixtures/instance.json")!!.readText())
            else {
                val json = JSONObject(Buffer().apply { it.body!!.writeTo(this) }.readUtf8())
                assertEquals("harassment", json.getString("reason"))
                assertEquals("detail", json.getString("details"))
                assertEquals("$POSTS/$id/comments/$other/reports", it.url.encodedPath)
                Reply(204, "")
            }
        })
        assertEquals("support@social.example", api.info(session).email)
        api.report(session, id, other, Reason.harassment, " detail ")
        assertThrows(IllegalArgumentException::class.java) { api.report(session, id, null, Reason.spam, "x".repeat(1001)) }
    }
}
