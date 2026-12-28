package it.brancatelli.imagobook.android

import java.io.IOException
import okhttp3.MultipartBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PublicationTest {
    @get:Rule val folder = TemporaryFolder()
    private val session = Session(origin("https://social.example"), "client", "sample", null, Long.MAX_VALUE)
    private fun fixture(name: String) = javaClass.getResource("/fixtures/$name.json")!!.readText()
    private val id = "5146b1f5-0e95-4be9-a194-25cb5d1d8081"
    private fun draft() = Draft(DraftFile(folder.newFile().apply { writeText("bytes") }, "image/jpeg", "jpg"))
    private fun limits() = JSONObject(fixture("instance")).getJSONObject("instanceUploadLimits")

    @Test fun multipartUsesOneFileAndExplicitAudienceAndLocationOnlyOnRequest() {
        var count = 0
        val api = OpenBook(Transport { request ->
            assertEquals("Bearer sample", request.header("Authorization"))
            assertEquals("social.example", request.url.host)
            if (count++ == 0) {
                assertEquals("/rest/v1/instance", request.url.encodedPath)
                assertEquals("GET", request.method)
                Reply(200, fixture("instance"))
            } else {
                assertEquals(POSTS, request.url.encodedPath)
                assertEquals("POST", request.method)
                val form = request.body as MultipartBody
                assertEquals(2, form.size)
                val json = form.part(0)
                assertEquals("form-data; name=\"post\"", json.headers!!["Content-Disposition"])
                assertEquals("application/json", json.body.contentType().toString().substringBefore(";"))
                val post = JSONObject(Buffer().also { json.body.writeTo(it) }.readUtf8())
                assertEquals("", post.getString("postContent"))
                assertEquals("followers", post.getString("postVisibility"))
                assertFalse(post.has("postAttributes"))
                val file = post.getJSONArray("postAttachments").getJSONObject(0)
                assertEquals("Una foto", file.getString("mediaAltText"))
                assertEquals("attachment1", file.getString("filePart"))
                assertTrue(form.part(1).headers!!["Content-Disposition"]!!.contains("name=\"attachment1\""))
                assertEquals("bytes", Buffer().also { form.part(1).body.writeTo(it) }.readUtf8())
                Reply(201, fixture("post-created"))
            }
        })
        val draft = draft().copy(caption = "  ", alt = "Una foto", audience = Audience.FOLLOWERS)
        assertEquals(Publication.Published, api.submit(session, draft) {})
        val local = draft.copy(location = Coordinates(60.2, 24.9)).multipart(limits())
        val json = JSONObject(Buffer().also { local.part(0).body.writeTo(it) }.readUtf8())
        val point = json.getJSONObject("postAttributes").getJSONObject("postLocation")
        assertEquals(60.2, point.getDouble("locationLatitude"), .0001)
        assertEquals(24.9, point.getDouble("locationLongitude"), .0001)
        assertEquals(2, count)
    }

    @Test fun policyBlocksUnsupportedMediaAndCountsTheEntireRequestBeforeUpload() {
        val draft = draft()
        val video = draft.copy(media = draft.media.copy(mime = "video/mp4", extension = "mp4"))
        assertEquals(UploadIssue.NO_VIDEO, assertThrows(UploadError::class.java) { video.multipart(limits()) }.issue)
        assertThrows(UploadError::class.java) { draft.multipart(limits().put("maxAttachmentsPerPost", 0)) }
        assertThrows(UploadError::class.java) { draft.multipart(limits().put("maxAttachmentBytes", 4)) }
        assertThrows(UploadError::class.java) { draft.multipart(limits().put("maxRequestBytes", 10)) }
        assertThrows(IllegalArgumentException::class.java) { draft.multipart(limits().put("maxAttachmentBytes", "999")) }
        val allowed = limits().put("maxRequestBytes", JSONObject.NULL).put("maxVideoAttachmentBytes", 5)
        assertTrue(video.multipart(allowed).contentLength() > 5)
        assertEquals(1000, draft.copy(alt = "🌿".repeat(1000)).altLength)
        assertThrows(IllegalArgumentException::class.java) { draft.copy(alt = "🌿".repeat(1001)).multipart(allowed) }
        val api = OpenBook(Transport { check(it.method == "GET"); Reply(200, "{}") })
        assertThrows(org.json.JSONException::class.java) { api.submit(session, draft) { fail() } }
    }

    @Test fun lostResponseAndServerErrorNeverReplayOrClaimFailureAfterSending() {
        val draft = draft()
        for (code in listOf(0, 500, 503, 200, 201, 202)) {
            var sends = 0
            val api = OpenBook(Transport {
                if (it.method == "GET") Reply(200, fixture("instance")) else {
                    sends++
                    if (code == 0) throw IOException()
                    Reply(code, "broken")
                }
            })
            val result = api.submit(session, draft) {}
            assertEquals(1, sends)
            assertEquals(when (code) {
                201 -> Publication.Published
                202 -> Publication.Accepted(null)
                else -> Publication.Uncertain
            }, result)
        }
    }

    @Test fun acceptedUploadUsesOnlyVerifiedStatusReadsAndRejectsMismatchedReceipts() {
        val draft = draft()
        val monitor = "https://social.example$PUBLICATIONS$id"
        val api = OpenBook(Transport {
            when (it.url.encodedPath) {
                "/rest/v1/instance" -> Reply(200, fixture("instance"))
                POSTS -> Reply(202, fixture("post-accepted"), location = "https://other.example$PUBLICATIONS$id")
                else -> {
                    assertEquals(monitor, it.url.toString())
                    assertEquals("GET", it.method)
                    Reply(200, fixture("publication"))
                }
            }
        })
        assertEquals(Publication.Accepted(id), api.submit(session, draft) {})
        assertEquals(Publication.Accepted(id), api.publication(session, id))
        assertEquals(id, Reply(202, "", location = monitor).monitorId(session.instance))
        assertNull(Reply(202, "", location = "https://other.example$PUBLICATIONS$id").monitorId(session.instance))
        assertThrows(Failure::class.java) { api.publication(session, "../me") }
        val other = OpenBook(Transport { Reply(200, fixture("publication").replace(id, id.replaceFirst('5','4'))) })
        assertThrows(Failure::class.java) { other.publication(session, id) }
        val failed = OpenBook(Transport { Reply(200, fixture("publication").replace("pending", "failed")) })
        assertEquals(UploadIssue.PROCESSING, assertThrows(UploadError::class.java) { failed.publication(session, id) }.issue)
        val success = OpenBook(Transport { Reply(200, fixture("publication").replace("pending", "published")) })
        assertEquals(Publication.Published, success.publication(session, id))
    }

    @Test fun optionalPostGeneratorDoesNotChangeHowExistingPostsAreRead() {
        val json = JSONObject(fixture("post-created"))
        val post = decodePost(json)
        json.put("postGenerator", JSONObject().put("name", "Example").put("platform", "Android"))
        assertEquals(post.copy(info = post.info!!.copy(generator = "Example (Android)")), decodePost(json))
    }
}
