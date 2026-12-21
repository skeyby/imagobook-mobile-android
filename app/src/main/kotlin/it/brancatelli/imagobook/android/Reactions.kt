package it.brancatelli.imagobook.android

import kotlinx.coroutines.CancellationException

enum class LikeIssue { REJECTED, UNCERTAIN, RELOAD }

data class Reaction(
    val liked: Boolean, val count: Int?, val busy: Boolean = false,
    val issue: LikeIssue? = null, val status: Int? = null
) {
    constructor(post: Post) : this(post.liked, post.likesCount)
    val mustRead get() = issue == LikeIssue.UNCERTAIN || issue == LikeIssue.RELOAD
}

// A failed read after a confirmed write preserves the new heart, with no fabricated count.
// An ambiguous result can only be recovered through a GET.
fun OpenBook.react(
    session: Session, id: String, previous: Reaction, readOnly: Boolean,
    beforeRead: () -> Unit = {}
): Reaction {
    var confirmed = previous
    var writing = !readOnly && !previous.mustRead
    return try {
        if (writing) {
            like(session, id, !previous.liked)
            confirmed = Reaction(!previous.liked, null)
            writing = false
        }
        beforeRead()
        Reaction(post(session, id))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is Failure && e.problem == Problem.SESSION) throw e
        val status = (e as? Failure)?.status
        when {
            writing && status != null && status in 400..499 && status != 408 ->
                previous.copy(issue = LikeIssue.REJECTED, status = status)
            writing || previous.issue == LikeIssue.UNCERTAIN ->
                previous.copy(count = null, issue = LikeIssue.UNCERTAIN, status = status)
            else -> confirmed.copy(issue = LikeIssue.RELOAD, status = status)
        }
    }
}
