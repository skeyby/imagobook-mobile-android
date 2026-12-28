package it.brancatelli.imagobook.android

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal class WriteUnconfirmed : Exception()
internal class VerificationRequired : Exception()

internal fun OpenBook.write(session: Session, path: String, method: String, body: JSONObject?,
                            vararg success: Int): Reply {
    val url = session.instance.newBuilder().encodedPath("/rest/v1/$path").build()
    val payload = body?.toString()?.toRequestBody("application/json".toMediaType()) ?: ByteArray(0).toRequestBody()
    val request = authenticated(url, session).method(method, payload).build()
    val reply = try { transport.send(request) }
    catch (e: java.util.concurrent.CancellationException) { throw e }
    catch (_: Exception) { throw WriteUnconfirmed() }
    when {
        reply.status in success -> return reply
        reply.status == 401 -> throw Failure(Problem.SESSION)
        reply.status == 403 && runCatching { JSONObject(reply.body).optString("code") }.getOrNull() ==
            "emailVerificationRequired" -> throw VerificationRequired()
        reply.status !in 400..499 || reply.status == 408 -> throw WriteUnconfirmed()
        else -> throw Failure(Problem.SERVER, reply.status)
    }
}

internal fun OpenBook.comment(auth: Session, id: String, text: String): Comment? {
    require(text.isNotBlank())
    val post = checkedId(id)
    val result = write(auth, "posts/$post/comments", "POST", JSONObject().put("commentContent", text.trim()), 201)
    return runCatching { decodeComment(JSONObject(result.body), post) }.getOrNull()
}

internal fun OpenBook.boost(auth: Session, post: Post) {
    val path = "posts/${checkedId(post.id)}/announce"
    when (post.directBoost) {
        true -> write(auth, path, "DELETE", null, 204)
        false -> {
            require(post.visibility in listOf("public", "unlisted"))
            write(auth, path, "PUT", null, 201, 204)
        }
        null -> throw Failure(Problem.SERVER)
    }
}

internal data class Recipient(val author: Author, val handle: String)

internal fun OpenBook.recipients(auth: Session, term: String, self: String): List<Recipient> {
    require(term.trim().length >= 2)
    val url = auth.instance.newBuilder().encodedPath("/rest/v1/search")
        .addQueryParameter("type", "profile").addQueryParameter("q", term.trim()).build()
    val rows = JSONObject(read(url, auth).body).getJSONArray("profiles")
    return (0 until rows.length()).mapNotNull { index ->
        val person = rows.getJSONObject(index)
        if (person.text("personStatus") in listOf("inactive", "deleted")) return@mapNotNull null
        val author = author(person)
        if (author.id == self) null else Recipient(author,
            "@${person.required("personUsername")}@${person.required("personDomain")}")
    }.distinctBy { it.author.id }
}

internal data class SharedItem(val type: String, val id: String, val title: String, val external: String?) {
    fun reference(): JSONObject = JSONObject().put("shareType", type).apply {
        when (type) {
            "person", "post" -> put(type + "Id", checkedId(id))
            "hashtag" -> put("hashtagName", SocialLink.Tag(id).name)
            else -> throw Failure(Problem.SERVER)
        }
    }
}

internal fun OpenBook.sendShare(auth: Session, to: String, self: String, item: SharedItem, text: String) {
    require(checkedId(to) != checkedId(self))
    val body = JSONObject().put("messageShare", item.reference())
    val message = text.trim()
    require(message.codePointCount(0, message.length) <= 5000)
    if (message.isNotEmpty()) body.put("messageContent", message)
    write(auth, "persons/${checkedId(to)}/messages", "POST", body, 201)
}
