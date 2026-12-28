package it.brancatelli.imagobook.android

import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject

enum class Problem { ORIGIN, CALLBACK, DENIED, SESSION, CLIENT, NETWORK, SERVER, CURSOR, STORAGE, BROWSER, UNAVAILABLE, FORBIDDEN }
class Failure(val problem: Problem, val status: Int? = null) : Exception()

fun origin(input: String): HttpUrl {
    val address = input.trim()
    val implicit = "://" !in address
    val raw = if (implicit) "https://$address" else address
    val uri = runCatching { URI(raw) }.getOrNull() ?: throw Failure(Problem.ORIGIN)
    val authority = uri.rawAuthority ?: throw Failure(Problem.ORIGIN)
    if (authority.isEmpty() || uri.rawUserInfo != null || '@' in authority || uri.rawPath !in listOf("", "/")
    ) throw Failure(Problem.ORIGIN)
    // Ignore colons inside IPv6 literals. OkHttp normalizes empty and signed ports.
    val separator = authority.lastIndexOf(':')
    if (separator > authority.lastIndexOf(']')) {
        val port = authority.substring(separator + 1)
        if (port.isEmpty() || port.any { it !in '0'..'9' }) throw Failure(Problem.ORIGIN)
    }
    val url = raw.toHttpUrlOrNull() ?: throw Failure(Problem.ORIGIN)
    if (!url.isHttps || url.query != null || url.fragment != null) throw Failure(Problem.ORIGIN)
    if (implicit && (url.host == "http" || url.host == "https")) throw Failure(Problem.ORIGIN)
    return url
}

class Login(val instance: HttpUrl, val client: String, val state: String, val verifier: String, val started: Long)
class Session(val instance: HttpUrl, val client: String, val token: String, val refresh: String?, val expires: Long)

object OAuth {
    const val REDIRECT = "it.brancatelli.imagobook.android://oauth/callback"
    private val random = SecureRandom()
    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun nonce() = encode(ByteArray(32).also(random::nextBytes))

    fun authorize(login: Login): HttpUrl = login.instance.newBuilder()
        .encodedPath("/oauth/authorize")
        .addQueryParameter("client_id", login.client)
        .addQueryParameter("redirect_uri", REDIRECT)
        .addQueryParameter("response_type", "code")
        .addQueryParameter("scope", "api")
        .addQueryParameter("state", login.state)
        .addQueryParameter("code_challenge", encode(MessageDigest.getInstance("SHA-256").digest(login.verifier.toByteArray())))
        .addQueryParameter("code_challenge_method", "S256")
        .build()

    fun code(callback: String, login: Login, now: Long): String {
        if (callback.substringBefore('?') != REDIRECT || '#' in callback ||
            now - login.started !in 0L..600_000L) throw Failure(Problem.CALLBACK)
        val fields = mutableMapOf<String, String>()
        fun decode(value: String) = URLDecoder.decode(value, "UTF-8")
        try {
            for (field in callback.substringAfter('?', "").split('&')) {
                val name = decode(field.substringBefore('='))
                if (fields.put(name, decode(field.substringAfter('=', ""))) != null) throw Failure(Problem.CALLBACK)
            }
        } catch (_: IllegalArgumentException) {
            throw Failure(Problem.CALLBACK)
        }
        if (fields["state"] != login.state) throw Failure(Problem.CALLBACK)
        if ("error" in fields) throw Failure(if (fields["error"] == "invalid_client") Problem.CLIENT else Problem.DENIED)
        return fields["code"]?.takeIf { it.isNotBlank() } ?: throw Failure(Problem.CALLBACK)
    }
}

class Reply(val status: Int, val body: String, val link: String = "", val location: String? = null)
fun interface Transport { fun send(request: Request): Reply }

internal fun Transport.localized(language: () -> String) = Transport { request ->
    send(request.newBuilder().header("Accept-Language", language()).build())
}

class ApiTransport : Transport {
    private val http = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(30, TimeUnit.SECONDS).build()

    override fun send(request: Request): Reply {
        // Registration and code exchange must never be replayed by a transport follow-up.
        val body = request.body
        val outbound = if (body == null) request else request.newBuilder()
            .method(request.method, object : RequestBody() {
                override fun isOneShot() = true
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
            }).build()
        val publication = request.method == "POST" && request.url.encodedPath == POSTS
        val call = http.newCall(outbound)
        request.tag(Upload::class.java)?.attach(call)
        if (publication) call.timeout().timeout(10, TimeUnit.MINUTES)
        return call.execute().use { response ->
            // Once received, a creation status is definitive even if the body is truncated.
            if (publication && response.code == 201) return@use Reply(201, "")
            val body = try {
                val source = response.body.source()
                if (source.request(8L * 1024 * 1024 + 1)) throw IOException()
                source.readUtf8()
            } catch (e: IOException) {
                val created = request.method == "POST" && response.code == 201 &&
                    (request.url.encodedPath.endsWith("/comments") || request.url.encodedPath.endsWith("/messages"))
                if (!created && !(publication && response.code == 202)) throw e
                ""
            }
            Reply(response.code, body, response.headers("Link").joinToString(","), response.header("Location"))
        }
    }
}

class OpenBook(internal val transport: Transport, private val now: () -> Long = System::currentTimeMillis) {
    fun register(instance: HttpUrl): String {
        val json = JSONObject().put("client_name", "ImagoBook")
            .put("redirect_uris", JSONArray().put(OAuth.REDIRECT))
            .put("token_endpoint_auth_method", "none")
            .put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
            .put("response_types", JSONArray().put("code")).put("scope", "api")
        val response = transport.send(Request.Builder().url(instance.newBuilder().encodedPath("/oauth/register").build())
            .post(json.toString().toRequestBody("application/json".toMediaType())).build())
        if (response.status != 201) throw Failure(Problem.SERVER)
        return JSONObject(response.body).required("client_id")
    }

    fun exchange(login: Login, code: String) = token(login.instance, login.client, null,
        FormBody.Builder().add("grant_type", "authorization_code").add("code", code)
            .add("redirect_uri", OAuth.REDIRECT).add("code_verifier", login.verifier))

    fun refresh(session: Session) = token(session.instance, session.client, session.refresh,
        FormBody.Builder().add("grant_type", "refresh_token")
            .add("refresh_token", session.refresh ?: throw Failure(Problem.SESSION)))

    private fun token(instance: HttpUrl, client: String, previous: String?, form: FormBody.Builder): Session {
        val response = transport.send(Request.Builder().url(instance.newBuilder().encodedPath("/oauth/token").build())
            .post(form.add("client_id", client).build()).build())
        if (response.status in listOf(400, 401)) {
            val error = runCatching { JSONObject(response.body).optString("error") }.getOrNull()
            throw Failure(if (error == "invalid_client") Problem.CLIENT else Problem.SESSION)
        }
        if (response.status != 200) throw Failure(Problem.SERVER)
        val obj = JSONObject(response.body)
        val seconds = obj.getLong("expires_in")
        if (obj.required("token_type") != "Bearer" || seconds !in 1..(Long.MAX_VALUE - now()) / 1000)
            throw Failure(Problem.SERVER)
        return Session(instance, client, obj.required("access_token"), obj.text("refresh_token") ?: previous,
            now() + seconds * 1000)
    }

    internal fun authenticated(url: HttpUrl, session: Session) = Request.Builder().url(url)
        .header("Accept", "application/json, application/problem+json")
        .header("Authorization", "Bearer " + session.token)

    internal fun read(url: HttpUrl, session: Session): Reply {
        val response = transport.send(authenticated(url, session).build())
        val problem = when (response.status) {
            200 -> return response
            401 -> Problem.SESSION
            403 -> Problem.FORBIDDEN
            404 -> Problem.UNAVAILABLE
            422 -> Problem.CURSOR
            else -> Problem.SERVER
        }
        throw Failure(problem, response.status)
    }

    internal fun uploadLimits(session: Session): JSONObject {
        val info = read(session.instance.resolve("/rest/v1/instance")!!, session)
        return JSONObject(info.body).getJSONObject("instanceUploadLimits")
    }

    internal fun submit(session: Session, draft: Draft, transfer: Upload? = null, beforeUpload: () -> Unit): Publication {
        val upload = draft.multipart(uploadLimits(session))
        val request = authenticated(session.instance.resolve(POSTS)!!, session)
            .tag(Upload::class.java, transfer).post(transfer?.tracking(upload) ?: upload).build()
        beforeUpload()
        if (transfer?.begin() == false) throw java.util.concurrent.CancellationException()
        val response = try {
            transport.send(request)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (_: Exception) {
            return Publication.Uncertain
        }
        return when (response.status) {
            201 -> Publication.Published
            202 -> Publication.Accepted(response.monitorId(session.instance))
            401 -> throw Failure(Problem.SESSION)
            400, 403, 413, 415, 422, 429 -> {
                val code = runCatching { JSONObject(response.body).text("code") }.getOrNull()
                throw UploadError(when {
                    response.status == 403 && code == "emailVerificationRequired" -> UploadIssue.EMAIL
                    response.status == 413 -> UploadIssue.TOO_LARGE
                    response.status == 429 -> UploadIssue.RATE
                    else -> UploadIssue.REFUSED
                }, response.status)
            }
            else -> Publication.Uncertain
        }
    }

    fun publication(session: Session, id: String): Publication {
        val expected = checkedId(id)
        val url = session.instance.resolve(PUBLICATIONS + expected)!!
        val result = JSONObject(read(url, session).body)
        val status = result.required("postPublicationStatus")
        if (result.id("postPublicationId") != expected || !result.has("postId")) throw Failure(Problem.SERVER)
        if (!result.isNull("postId")) {
            if (status != "published") throw Failure(Problem.SERVER)
            result.id("postId")
        }
        return when (status) {
            "pending", "processing" -> Publication.Accepted(expected)
            "published" -> Publication.Published
            "failed" -> throw UploadError(UploadIssue.PROCESSING)
            else -> throw Failure(Problem.SERVER)
        }
    }

    fun account(session: Session): Author {
        val url = session.instance.newBuilder().encodedPath("/rest/v1/me").build()
        return author(JSONObject(read(url, session).body).getJSONObject("myPerson"), full = true)
    }

    fun profile(session: Session, personId: String, mention: SocialLink.Mention? = null): Profile {
        val id = checkedId(personId)
        val url = session.instance.newBuilder().encodedPath("/rest/v1/persons/$id").build()
        val obj = JSONObject(read(url, session).body)
        val person = author(obj, full = true)
        if (person.id != id) throw Failure(Problem.SERVER)
        val username = obj.required("personUsername")
        val domain = obj.required("personDomain")
        if (mention != null && !mention.matches(username, domain)) throw Failure(Problem.UNAVAILABLE)
        val attributes = obj.getJSONObject("personAttributes")
        return Profile(person, "@$username@$domain", obj.getJSONObject("personProfile").text("personSummary"),
            canRequest = obj.required("personStatus") == "active" && !attributes.getBoolean("personSuspended"),
            requiresApproval = attributes.getBoolean("personFollowApproval"), uri = obj.text("personUri"))
    }

    fun resolve(session: Session, mention: SocialLink.Mention, beforeProfile: () -> Unit = {}): Profile {
        val url = session.instance.newBuilder().encodedPath("/rest/v1/search")
            .addQueryParameter("q", mention.handle).addQueryParameter("type", "profile").build()
        val profiles = JSONObject(read(url, session).body).getJSONArray("profiles")
        val matches = mutableSetOf<String>()
        for (index in 0 until profiles.length()) {
            val person = profiles.getJSONObject(index)
            if (person.text("personStatus") == "deleted") continue
            if (mention.matches(person.required("personUsername"), person.required("personDomain"))) {
                matches.add(person.id("personId"))
            }
        }
        val id = matches.singleOrNull() ?: throw Failure(Problem.UNAVAILABLE)
        beforeProfile()
        return profile(session, id, mention)
    }

    fun follow(session: Session, target: FollowTarget, action: FollowAction = FollowAction.READ): FollowStatus {
        val url = session.instance.newBuilder().encodedPath(target.path).build()
        val reply = if (action == FollowAction.READ) read(url, session) else {
            val method = if (action == FollowAction.REQUEST) "PUT" else "DELETE"
            transport.send(authenticated(url, session).method(method, ByteArray(0).toRequestBody()).build())
        }
        if (reply.status == 401) throw Failure(Problem.SESSION)
        if (action == FollowAction.REMOVE) {
            if (reply.status != 204) throw Failure(Problem.SERVER, reply.status)
            return FollowStatus.NONE
        }
        if (action == FollowAction.REQUEST && reply.status !in 200..201) throw Failure(Problem.SERVER, reply.status)
        val status = when (JSONObject(reply.body).required("followStatus")) {
            "none" -> FollowStatus.NONE
            "pending" -> FollowStatus.PENDING
            "accepted" -> FollowStatus.ACCEPTED
            else -> throw Failure(Problem.SERVER)
        }
        if (action == FollowAction.REQUEST && status == FollowStatus.NONE ||
            target is FollowTarget.Hashtag && status == FollowStatus.PENDING) throw Failure(Problem.SERVER)
        return status
    }

    fun page(session: Session, next: HttpUrl?, source: Source = Source.Home): Page {
        require(source !is Source.Comments && source != Source.Blocks)
        val url = source.url(session.instance, next)
        val response = read(url, session)
        val posts = decodePosts(response.body)
        return Page(posts, if (posts.isEmpty()) null else continuation(response.link, url, session.instance, source))
    }

    fun post(session: Session, postId: String): Post {
        val id = checkedId(postId)
        val url = session.instance.newBuilder().encodedPath("$POSTS/$id").build()
        val post = decodePost(JSONObject(read(url, session).body))
        if (post.id != id) throw Failure(Problem.SERVER)
        return post
    }

    fun like(session: Session, postId: String, liked: Boolean) {
        val url = session.instance.newBuilder().encodedPath("$POSTS/" + checkedId(postId) + "/like").build()
        val request = authenticated(url, session)
            .method(if (liked) "PUT" else "DELETE", ByteArray(0).toRequestBody()).build()
        val status = transport.send(request).status
        if (status == 204 || (liked && status == 201)) return
        throw Failure(if (status == 401) Problem.SESSION else Problem.SERVER, status)
    }

    fun comments(session: Session, postId: String, next: HttpUrl?): DiscussionPage {
        val source = Source.Comments(postId)
        val url = source.url(session.instance, next)
        val response = read(url, session)
        val items = JSONArray(response.body)
        val comments = List(items.length()) { decodeComment(items.getJSONObject(it), postId) }
        return DiscussionPage(comments, if (comments.isEmpty()) null else continuation(response.link, url, session.instance, source))
    }
}
