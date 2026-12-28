package it.brancatelli.imagobook.android

import java.time.OffsetDateTime
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

const val POSTS = "/rest/v1/posts"
private val uuid = Regex("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}")
private val linkItem = Regex("""<([^>]+)>([^,<]*)""")
private val nextRelation = Regex("""(?i);\s*rel\s*=\s*(?:"next"|next)(?:\s|;|$)""")
fun checkedId(value: String) = value.lowercase().also {
    if (!uuid.matches(it)) throw Failure(Problem.SERVER)
}

sealed class Source(val path: String, val query: String) {
    object Blocks : Source("/rest/v1/me/blocks", "limit=20")
    object Home : Source(POSTS, "engine=timeline&sort=postTimelineAt&direction=desc&limit=20")
    class Person(id: String) : Source("/rest/v1/persons/" + checkedId(id) + "/posts", "sort=postTimelineAt&direction=desc")
    class Hashtag(tag: SocialLink.Tag) : Source("/rest/v1/hashtags/" + tag.name + "/posts", "sort=postPublishedAt&direction=desc&limit=20")
    class Comments(id: String) : Source("$POSTS/" + checkedId(id) + "/comments", "sort=commentPublishedAt&direction=asc&limit=20")

    fun url(instance: HttpUrl, next: HttpUrl?) = next?.also { validatePage(it, instance, this) }
        ?: instance.newBuilder().encodedPath(path).query(query).build()
}

fun validatePage(url: HttpUrl, origin: HttpUrl, source: Source = Source.Home) {
    fun checkPage(valid: Boolean) { if (!valid) throw Failure(Problem.CURSOR) }
    checkPage(url.isHttps && url.host == origin.host && url.port == origin.port &&
        url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
        url.encodedPath == origin.newBuilder().encodedPath(source.path).build().encodedPath)
    val names = url.queryParameterNames
    val allowed = when (source) {
        Source.Blocks -> setOf("limit", "after")
        Source.Home -> setOf("engine", "limit", "sort", "direction", "after", "afterAt")
        is Source.Person -> setOf("sort", "direction", "after", "afterAt")
        is Source.Comments, is Source.Hashtag -> setOf("sort", "direction", "limit", "after")
    }
    checkPage(names.size == url.querySize && allowed.containsAll(names))
    fun param(key: String) = url.queryParameter(key).orEmpty()
    checkPage(uuid.matches(param("after")))
    checkPage("limit" !in names || param("limit").toIntOrNull() in 1..100)
    if (source == Source.Blocks) return
    if (source is Source.Comments || source is Source.Hashtag) {
        val comments = source is Source.Comments
        checkPage("sort" !in names || param("sort") == (if (comments) "commentPublishedAt" else "postPublishedAt"))
        checkPage("direction" !in names || param("direction") == (if (comments) "asc" else "desc"))
    } else {
        checkPage(source != Source.Home || param("engine") == "timeline")
        checkPage("sort" !in names || param("sort") == "postTimelineAt")
        checkPage("direction" !in names || param("direction") == "desc")
        checkPage(runCatching { OffsetDateTime.parse(param("afterAt")) }.isSuccess)
    }
}

fun continuation(header: String, current: HttpUrl, instance: HttpUrl, source: Source = Source.Home): HttpUrl? {
    if (header.isBlank()) return null
    val links = linkItem.findAll(header).filter { nextRelation.containsMatchIn(it.groupValues[2]) }.toList()
    if (links.isEmpty() && !nextRelation.containsMatchIn(header)) return null
    val target = links.singleOrNull()?.groupValues?.get(1) ?: throw Failure(Problem.CURSOR)
    val next = current.resolve(target) ?: throw Failure(Problem.CURSOR)
    validatePage(next, instance, source)
    return next
}

fun JSONObject.text(key: String) = (opt(key) as? String)?.takeIf { it.isNotBlank() }
fun JSONObject.required(key: String) = text(key) ?: throw Failure(Problem.SERVER)
fun JSONObject.id(key: String) = checkedId(required(key))

data class Profile(val author: Author, val handle: String, val biography: String?,
                   val canRequest: Boolean, val requiresApproval: Boolean, val uri: String?)

fun mediaUrl(value: String?) = value?.toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.username.isEmpty() && it.password.isEmpty()
}?.toString()

data class Author(val id: String, val name: String, val avatar: String?, val type: String?,
                  val status: String? = null, val handle: String? = null) {
    val deleted get() = status == "deleted"
}
fun author(person: JSONObject, full: Boolean = false): Author {
    val status = person.text("personStatus")
    if (status == "deleted") {
        if (full) throw Failure(Problem.UNAVAILABLE)
        return Author(person.id("personId"), "", null, null, status)
    }
    val profile = if (full) person.getJSONObject("personProfile") else person
    return Author(person.id("personId"), profile.text("personName") ?: person.required("personUsername"),
        mediaUrl(profile.text("personAvatar")), person.text("personType"), status,
        if (full) person.text("personUsername")?.let { user ->
            person.text("personDomain")?.let { domain -> "@$user@$domain" }
        } else null)
}

data class Media(val id: String, val url: String, val preview: String?, val mime: String,
                 val width: Int?, val height: Int?, val alt: String?, val exif: Exif? = null) {
    val video get() = mime.startsWith("video/", ignoreCase = true)
    val visual get() = video || mime.startsWith("image/", ignoreCase = true)
    val aspect get() = if (width != null && height != null) (width.toFloat() / height).coerceIn(.25f, 5f) else 1f
    // Fragments are not sent over HTTP. A time offset does not make a video a poster.
    val safePreview get() = mediaUrl(preview)?.takeUnless {
        video && it.substringBefore('#') == mediaUrl(url)?.substringBefore('#')
    }
}

data class Post(val id: String, val author: Author, val content: String, val gated: Boolean,
                val warning: String?, val attachments: List<Media>, val liked: Boolean, val sharedBy: Author?,
                val likesCount: Int? = null, val uri: String? = null,
                val info: PostInfo? = null, val quote: Post? = null, val visibility: String? = null,
                val directBoost: Boolean? = null) {
    fun sameContent(other: Post) = id == other.id && gated == other.gated && warning == other.warning &&
        content == other.content && uri == other.uri && attachments == other.attachments &&
        info == other.info && quote == other.quote

    val visuals = attachments.filter { it.visual }
}
data class Page(val posts: List<Post>, val next: HttpUrl?)

fun decodePosts(body: String): List<Post> {
    val array = JSONArray(body)
    return List(array.length()) { decodePost(array.getJSONObject(it)) }
}

fun attachments(items: JSONArray?): List<Media> {
    if (items == null) return emptyList()
    return List(items.length()) {
        val m = items.getJSONObject(it)
        Media(m.id("mediaId"), m.required("mediaUrl"), m.text("mediaPreviewUrl"), m.required("mediaMimeType"),
            m.optInt("mediaWidth").takeIf { w -> w > 0 }, m.optInt("mediaHeight").takeIf { h -> h > 0 },
            m.text("mediaAltText"), m.optJSONObject("mediaExif")?.exif())
    }
}

fun decodePost(post: JSONObject): Post = decodePost(post, true)

private fun decodePost(post: JSONObject, allowQuote: Boolean): Post = Post(
    post.id("postId"), author(post.getJSONObject("postAuthor")), post.getString("postContent"),
    post.getBoolean("postCW"), post.text("postCWText"), attachments(post.optJSONArray("postAttachments")),
    post.getJSONObject("postMyInteractions").getBoolean("postLiked"),
    post.optJSONObject("postAnnounce")?.let { author(it.getJSONObject("announceAuthor")) },
    post.optJSONObject("postCounters")?.optInt("postLikesCount", -1)?.takeIf { it >= 0 }, post.text("postUri"),
    post.postInfo(), if (!allowQuote) null else post.optJSONObject("postQuotedPost")?.let { quote ->
        runCatching { decodePost(quote, false) }.getOrNull()?.takeIf {
            it.id != post.id("postId") && it.visibility in listOf("public", "unlisted")
        }
    }, post.text("postVisibility"), post.getJSONObject("postMyInteractions").opt("postDirectAnnounced") as? Boolean
)

// One reader per feed. Advance through invisible pages, retaining the failed cursor for explicit retry.
class Timeline {
    private val seen = mutableSetOf<String>()
    private val cursors = mutableSetOf<Pair<String, String?>>()
    private var next: HttpUrl? = null
    var finished = false
        private set

    // A cancelled read must not advance the cursor of the retained screen.
    fun snapshot() = Timeline().also {
        it.seen.addAll(seen)
        it.cursors.addAll(cursors)
        it.next = next
        it.finished = finished
    }

    fun load(fetch: (HttpUrl?) -> Page): List<Post> {
        while (!finished) {
            val page = fetch(next)
            val added = page.posts.filter { seen.add(it.id) && it.visuals.isNotEmpty() }
            next = page.next
            val cursor = page.next
            finished = page.posts.isEmpty() || cursor == null || !cursors.add(
                cursor.queryParameter("after")!!.lowercase() to cursor.queryParameter("afterAt"))
            if (added.isNotEmpty()) return added
        }
        return emptyList()
    }
}
