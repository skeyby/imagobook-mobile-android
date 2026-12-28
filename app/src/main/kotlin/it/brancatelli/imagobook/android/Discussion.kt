package it.brancatelli.imagobook.android

import okhttp3.HttpUrl
import org.json.JSONObject

data class Comment(
    val id: String, val parent: String?, val author: Author, val content: String,
    val attachments: List<Media> = emptyList(), val uri: String? = null, val edited: Boolean = false, val hidden: Boolean = false
)

fun decodeComment(json: JSONObject, postId: String): Comment {
    if (json.id("commentPostId") != checkedId(postId)) throw Failure(Problem.SERVER)
    if (json.optBoolean("commentHidden")) return Comment(
        json.id("commentId"), json.text("commentParentId")?.let(::checkedId),
        Author("", "", null, null), "", hidden = true
    )
    return Comment(
        json.id("commentId"), json.text("commentParentId")?.let(::checkedId),
        author(json.getJSONObject("commentAuthor")), json.getString("commentContent"),
        attachments(json.optJSONArray("commentAttachments")), json.text("commentUri"), json.text("commentEditedAt") != null
    )
}

data class DiscussionPage(val comments: List<Comment>, val next: HttpUrl?)
data class ReplyRow(val comment: Comment, val depth: Int, val missingParent: Boolean, val parentName: String? = null) {
    val key get() = "comment-" + comment.id
}

data class Discussion(
    val comments: List<Comment> = emptyList(),
    val next: HttpUrl? = null,
    private val cursors: Set<String> = emptySet(),
    val finished: Boolean = false,
    val unsupported: Boolean = false,
    val pending: List<Comment> = emptyList()
) {
    fun created(comment: Comment): Discussion {
        if (comments.any { it.id == comment.id } || pending.any { it.id == comment.id }) return this
        return if (finished) copy(comments = comments + comment) else copy(pending = pending + comment)
    }

    fun append(page: DiscussionPage): Discussion {
        val cursor = page.next?.queryParameter("after")?.lowercase()
        val end = page.comments.isEmpty() || cursor == null || cursor in cursors
        val merged = comments.associateByTo(linkedMapOf()) { it.id }
        for (comment in page.comments) {
            if (comment.hidden || comment.id !in merged) merged[comment.id] = comment
        }
        if (end) for (item in pending) merged.putIfAbsent(item.id, item)
        return Discussion(merged.values.toList(), if (end) null else page.next,
            if (cursor == null) cursors else cursors + cursor, end, pending = if (end) emptyList() else pending)
    }

    // Rebuild after each page so a late parent can reclaim an orphan without affecting pagination.
    fun rows(): List<ReplyRow> = buildList {
        val ids = comments.mapTo(mutableSetOf()) { it.id }
        val children = comments.groupBy { it.parent }
        val visited = mutableSetOf<String>()
        val pending = ArrayDeque<ReplyRow>()
        fun walk(root: Comment) {
            val orphan = root.parent != null
            pending.add(ReplyRow(root, if (orphan) 1 else 0, orphan))
            while (pending.isNotEmpty()) {
                val row = pending.removeLast()
                if (!visited.add(row.comment.id)) continue
                add(row)
                for (child in children[row.comment.id].orEmpty().asReversed()) {
                    pending.add(ReplyRow(child, row.depth + 1, false, row.comment.author.name.takeIf { it.isNotBlank() }))
                }
            }
        }
        for (comment in comments) if (comment.parent !in ids) walk(comment)
        for (comment in comments) if (comment.id !in visited) walk(comment) // Cycles have no root.
    }
}

data class Detail(
    val source: Post, val selectedId: String,
    val post: Post? = null, val revealed: Boolean = false,
    val discussion: Discussion = Discussion()
) {
    val readable get() = post != null && (!post.gated || revealed)

    fun refreshed(canonical: Post) = loaded(canonical).copy(revealed = revealed && post?.sameContent(canonical) == true)

    fun loaded(canonical: Post) = copy(
        post = canonical.copy(sharedBy = source.sharedBy),
        revealed = source.gated && source.sameContent(canonical),
        discussion = Discussion()
    )
}
