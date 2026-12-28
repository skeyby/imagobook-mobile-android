package it.brancatelli.imagobook.android

import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

data class InstanceInfo(val name: String?, val description: String?, val icon: String?,
    val rules: String?, val privacy: String?, val email: String?, val contact: Author?)

internal fun OpenBook.info(auth: Session): InstanceInfo {
    val reply = read(auth.instance.resolve("/rest/v1/instance")!!, auth)
    val json = JSONObject(reply.body)
    val email = json.text("instanceContactEmail")?.takeIf {
        it.length <= 254 && it.matches(Regex("[a-zA-Z0-9_+.'-]+@[a-zA-Z0-9.-]+")) && contactUrl("mailto:$it") != null
    }
    val contact = json.optJSONObject("instanceContactPerson")?.let {
        runCatching { author(it) }.getOrNull()?.takeUnless { person -> person.deleted }
    }
    return InstanceInfo(json.text("instanceName"), json.text("instanceDescription"), mediaUrl(json.text("instanceIcon")),
        mediaUrl(json.text("instanceRulesUrl")), mediaUrl(json.text("instancePrivacyPolicyUrl")), email, contact)
}

data class Restriction(val blocking: Boolean, val blockedBy: Boolean) {
    val restricted get() = blocking || blockedBy
}

internal fun OpenBook.blockStatus(session: Session, id: String, change: Boolean? = null): Restriction {
    val path = "persons/${checkedId(id)}/block"
    val result = if (change == null) read(session.instance.resolve("/rest/v1/$path")!!, session)
        else write(session, path, if (change) "PUT" else "DELETE", null, 200)
    val state = runCatching {
        val json = JSONObject(result.body)
        Restriction(json.get("blocking") as Boolean, json.get("blockedBy") as Boolean)
    }.getOrNull()
    if (state == null || change != null && state.blocking != change) throw Failure(Problem.SERVER)
    return state
}

internal data class BlocksPage(val authors: List<Author>, val next: HttpUrl?)
internal fun OpenBook.blocks(session: Session, next: HttpUrl?): BlocksPage {
    val url = Source.Blocks.url(session.instance, next)
    val response = read(url, session)
    val rows = JSONArray(response.body)
    val authors = List(rows.length()) { author(rows.getJSONObject(it)) }
    val more = if (authors.isEmpty()) null else continuation(response.link, url, session.instance, Source.Blocks)
    if (more != null && more.queryParameter("after")?.lowercase() != authors.last().id) throw Failure(Problem.CURSOR)
    return BlocksPage(authors, more)
}

internal enum class Reason { spam, harassment, hate, illegal, other }

internal fun OpenBook.report(auth: Session, post: String, comment: String?, reason: Reason, text: String) {
    val target = "posts/${checkedId(post)}" + (comment?.let { "/comments/${checkedId(it)}" } ?: "")
    val body = JSONObject().put("reason", reason.name)
    val details = text.trim()
    require(details.codePointCount(0, details.length) <= 1000)
    if (details.isNotEmpty()) body.put("details", details)
    write(auth, "$target/reports", "POST", body, 204)
}

internal fun Screen.withRestrictions(ids: Set<String>): Screen {
    if (ids.isEmpty()) return this
    fun Post.filtered(): Post? {
        if (author.id in ids || sharedBy?.id in ids) return null
        return if (quote?.author?.id in ids) copy(quote = null) else this
    }
    val feed = posts.mapNotNull { it.filtered() }
    val item = detail?.post ?: return copy(posts = feed)
    val filtered = item.filtered() ?: return copy(posts = emptyList(), more = false, error = Problem.FORBIDDEN,
        detail = detail.copy(post = null, revealed = false, discussion = Discussion()))
    val thread = detail.discussion
    fun redact(comment: Comment) = if (comment.author.id !in ids) comment
        else Comment(comment.id, comment.parent, Author("", "", null, null), "", hidden = true)
    val clean = thread.copy(comments = thread.comments.map(::redact), pending = thread.pending.map(::redact))
    val updated = if (filtered !== item && item.gated) detail.copy(post = filtered, revealed = false, discussion = Discussion())
        else detail.copy(post = filtered, discussion = clean)
    return copy(posts = feed, detail = updated, more = more && updated.readable)
}

internal fun Author.canManageBlock(viewer: Author?, blocking: Boolean): Boolean {
    if (viewer == null || viewer.id.equals(id, ignoreCase = true)) return false
    if (blocking) return true
    if (status != "active") return false
    if (type == "person") return true
    val domain = handle?.substringAfterLast('@') ?: return false
    val local = viewer.handle?.substringAfterLast('@') ?: return false
    return type == "application" && !domain.equals(local, ignoreCase = true)
}
