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
        val draft = draft().describe("Una foto").copy(caption = "  ", audience = Audience.FOLLOWERS)
        assertEquals(Publication.Published, api.submit(session, draft) {})
        val local = draft.copy(location = Coordinates(60.2, 24.9)).multipart(limits())
        val json = JSONObject(Buffer().also { local.part(0).body.writeTo(it) }.readUtf8())
        val point = json.getJSONObject("postAttributes").getJSONObject("postLocation")
        assertEquals(60.2, point.getDouble("locationLatitude"), .0001)
        assertEquals(24.9, point.getDouble("locationLongitude"), .0001)
        assertEquals(2, count)
    }

    @Test fun mixedCarouselKeepsIdentityMetadataAndOrderAcrossMovesAndRemoval() {
        val photo = draft().describe("Foto")
        val video = DraftItem(draft().media.copy(mime = "video/mp4", extension = "mp4"), "Filmato")
        val mixed = photo.copy(items = photo.items + video, sensitive = true, reason = "  Spoiler 🌿  ",
            version = " 1.2 ", caption = "Testo").move(1)
        assertEquals(photo.media, mixed.media)
        val allowed = limits().put("maxVideoAttachmentBytes", 5000)
        val body = mixed.multipart(allowed)
        assertEquals(3, body.size)
        val json = JSONObject(Buffer().also { body.part(0).body.writeTo(it) }.readUtf8())
        assertTrue(json.getBoolean("postCW"))
        assertEquals("Spoiler 🌿", json.getString("postCWText"))
        assertFalse(json.has("postAttributes"))
        val generator = json.getJSONObject("postGenerator")
        assertEquals("ImagoBook", generator.getString("name"))
        assertEquals("Android", generator.getString("platform"))
        assertEquals("1.2", generator.getString("version"))
        for ((i, alt) in listOf("Filmato", "Foto").withIndex()) {
            val item = json.getJSONArray("postAttachments").getJSONObject(i)
            assertEquals(alt, item.getString("mediaAltText"))
            assertEquals("attachment${i + 1}", item.getString("filePart"))
            assertFalse(item.has("mediaExif"))
            assertTrue(body.part(i + 1).headers!!["Content-Disposition"]!!.contains("attachment${i + 1}"))
        }
        assertEquals("video/mp4", body.part(1).body.contentType().toString())
        assertEquals("image/jpeg", body.part(2).body.contentType().toString())
        val removed = mixed.without(video.media.file)
        assertEquals(0, removed.index)
        assertEquals("Foto", removed.selected.alt)
        assertEquals(removed, removed.without(removed.media.file))
        assertEquals(UploadIssue.FULL, assertThrows(UploadError::class.java) {
            mixed.multipart(allowed.put("maxAttachmentsPerPost", 1))
        }.issue)
        assertFalse(mixed.describe("🌿".repeat(1001)).copy(index = 0).valid)
    }

    @Test fun warningIsOptionalTrimmedAndCountsCodePoints() {
        val draft = draft().copy(sensitive = true, reason = "🌿".repeat(255) + "  ")
        fun fields(value: Draft) = JSONObject(Buffer().also { value.multipart(limits()).part(0).body.writeTo(it) }.readUtf8())
        assertEquals(255, draft.reasonLength)
        assertTrue(fields(draft).getBoolean("postCW"))
        assertFalse(fields(draft.copy(reason = " ")).has("postCWText"))
        val long = draft.copy(reason = draft.reason + "x")
        assertFalse(long.valid)
        assertThrows(IllegalArgumentException::class.java) { fields(long) }
        val off = fields(long.copy(sensitive = false, version = "x".repeat(33)))
        assertFalse(off.has("postCW"))
        assertFalse(off.has("postCWText"))
        assertFalse(off.getJSONObject("postGenerator").has("version"))
    }

    @Test fun sameUploadCannotDispatchTwiceEvenAfterALostResponse() {
        val draft = draft()
        val attempt = Upload {}
        var posts = 0
        val api = OpenBook(Transport { request ->
            if (request.method == "GET") Reply(200, fixture("instance"))
            else {
                posts++
                throw java.io.IOException()
            }
        })
        assertEquals(Publication.Uncertain, api.submit(session, draft, attempt) {})
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            api.submit(session, draft, attempt) {}
        }
        assertEquals(1, posts)
        assertFalse(attempt.stop())
    }

    @Test fun progressCountsMultipartBytesAndStoppedRequestCannotBeReplayed() {
        val draft = draft()
        draft.media.file.writeBytes(ByteArray(120000))
        val body = draft.multipart(limits())
        val updates = mutableListOf<UploadProgress>()
        val upload = Upload { updates.add(it) }
        val sink = Buffer()
        val tracked = upload.tracking(body)
        assertTrue(tracked.isOneShot())
        tracked.writeTo(sink)
        assertEquals(0L, updates.first().bytes)
        assertEquals(body.contentLength(), sink.size)
        assertEquals(UploadProgress(sink.size, sink.size), updates.last())
        assertTrue(updates.size > 2)
        assertTrue(updates.zipWithNext().all { (a, b) -> a.bytes < b.bytes })
        assertTrue(upload.stop())
        assertFalse(upload.begin())
        val api = OpenBook(Transport { check(it.method == "GET"); Reply(200, fixture("instance")) })
        assertThrows(java.util.concurrent.CancellationException::class.java) { api.submit(session, draft, upload) {} }
    }

    @Test fun policyBlocksUnsupportedMediaAndCountsTheEntireRequestBeforeUpload() {
        val draft = draft()
        val video = Draft(draft.media.copy(mime = "video/mp4", extension = "mp4"))
        assertEquals(UploadIssue.NO_VIDEO, assertThrows(UploadError::class.java) { video.multipart(limits()) }.issue)
        assertThrows(UploadError::class.java) { draft.multipart(limits().put("maxAttachmentsPerPost", 0)) }
        assertThrows(UploadError::class.java) { draft.multipart(limits().put("maxAttachmentBytes", 4)) }
        assertThrows(UploadError::class.java) { draft.multipart(limits().put("maxRequestBytes", 10)) }
        assertThrows(IllegalArgumentException::class.java) { draft.multipart(limits().put("maxAttachmentBytes", "999")) }
        val allowed = limits().put("maxRequestBytes", JSONObject.NULL).put("maxVideoAttachmentBytes", 5)
        assertTrue(video.multipart(allowed).contentLength() > 5)
        assertEquals(1000, draft.describe("🌿".repeat(1000)).selected.altLength)
        assertThrows(IllegalArgumentException::class.java) { draft.describe("🌿".repeat(1001)).multipart(allowed) }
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
        assertEquals(Publication.Accepted(null), api.submit(session, draft) {})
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
