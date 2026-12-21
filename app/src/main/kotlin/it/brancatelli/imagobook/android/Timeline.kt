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
private val keys = setOf("engine", "limit", "sort", "direction", "after", "afterAt")

fun validatePage(url: HttpUrl, origin: HttpUrl) {
    fun checkPage(valid: Boolean) { if (!valid) throw Failure(Problem.CURSOR) }
    checkPage(url.isHttps && url.host == origin.host && url.port == origin.port &&
        url.username.isEmpty() && url.password.isEmpty() && url.fragment == null && url.encodedPath == POSTS)
    val names = url.queryParameterNames
    checkPage(names.size == url.querySize && keys.containsAll(names))
    fun param(key: String) = url.queryParameter(key).orEmpty()
    checkPage(param("engine") == "timeline" && uuid.matches(param("after")))
    checkPage("sort" !in names || param("sort") == "postTimelineAt")
    checkPage("direction" !in names || param("direction") == "desc")
    checkPage("limit" !in names || param("limit").toIntOrNull() in 1..100)
    checkPage(runCatching { OffsetDateTime.parse(param("afterAt")) }.isSuccess)
}

fun continuation(header: String, current: HttpUrl, instance: HttpUrl): HttpUrl? {
    if (header.isBlank()) return null
    val links = linkItem.findAll(header).filter { nextRelation.containsMatchIn(it.groupValues[2]) }.toList()
    if (links.isEmpty() && !nextRelation.containsMatchIn(header)) return null
    val target = links.singleOrNull()?.groupValues?.get(1) ?: throw Failure(Problem.CURSOR)
    val next = current.resolve(target) ?: throw Failure(Problem.CURSOR)
    validatePage(next, instance)
    return next
}

fun JSONObject.text(key: String) = (opt(key) as? String)?.takeIf { it.isNotBlank() }
fun JSONObject.required(key: String) = text(key) ?: throw Failure(Problem.SERVER)
private fun JSONObject.id(key: String) = required(key).lowercase().also {
    if (!uuid.matches(it)) throw Failure(Problem.SERVER)
}

fun mediaUrl(value: String?) = value?.toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.username.isEmpty() && it.password.isEmpty()
}?.toString()

data class Author(val id: String, val name: String, val avatar: String?, val type: String?)
fun author(person: JSONObject, full: Boolean = false): Author {
    val profile = if (full) person.getJSONObject("personProfile") else person
    return Author(person.id("personId"), profile.text("personName") ?: person.required("personUsername"),
        mediaUrl(profile.text("personAvatar")), person.text("personType"))
}

data class Media(val id: String, val url: String, val preview: String?, val mime: String,
                 val width: Int?, val height: Int?, val alt: String?) {
    val video get() = mime.startsWith("video/", ignoreCase = true)
    val visual get() = video || mime.startsWith("image/", ignoreCase = true)
    val aspect get() = if (width != null && height != null) (width.toFloat() / height).coerceIn(.25f, 5f) else 1f
    val safePreview get() = mediaUrl(preview)?.takeUnless { video && it == mediaUrl(url) }
}

data class Post(val id: String, val author: Author, val content: String, val gated: Boolean,
                val warning: String?, val attachments: List<Media>, val liked: Boolean, val sharedBy: Author?) {
    val visuals = attachments.filter { it.visual }
}
data class Page(val posts: List<Post>, val next: HttpUrl?)

fun decodePosts(body: String): List<Post> {
    val array = JSONArray(body)
    return List(array.length()) { index ->
        val post = array.getJSONObject(index)
        val items = post.optJSONArray("postAttachments") ?: JSONArray()
        val media = List(items.length()) {
            val m = items.getJSONObject(it)
            Media(m.id("mediaId"), m.required("mediaUrl"), m.text("mediaPreviewUrl"), m.required("mediaMimeType"),
                m.optInt("mediaWidth").takeIf { w -> w > 0 }, m.optInt("mediaHeight").takeIf { h -> h > 0 },
                m.text("mediaAltText"))
        }
        Post(post.id("postId"), author(post.getJSONObject("postAuthor")), post.getString("postContent"),
            post.getBoolean("postCW"), post.text("postCWText"), media,
            post.getJSONObject("postMyInteractions").getBoolean("postLiked"),
            post.optJSONObject("postAnnounce")?.let { author(it.getJSONObject("announceAuthor")) })
    }
}

// One reader per session. Advance through invisible pages, retaining the failed cursor for explicit retry.
class Timeline {
    private val seen = mutableSetOf<String>()
    private val cursors = mutableSetOf<Pair<String, String>>()
    private var next: HttpUrl? = null
    var finished = false
        private set

    fun load(fetch: (HttpUrl?) -> Page): List<Post> {
        while (!finished) {
            val page = fetch(next)
            val added = page.posts.filter { seen.add(it.id) && it.visuals.isNotEmpty() }
            next = page.next
            val cursor = page.next
            finished = page.posts.isEmpty() || cursor == null || !cursors.add(
                cursor.queryParameter("after")!!.lowercase() to cursor.queryParameter("afterAt")!!)
            if (added.isNotEmpty()) return added
        }
        return emptyList()
    }
}
