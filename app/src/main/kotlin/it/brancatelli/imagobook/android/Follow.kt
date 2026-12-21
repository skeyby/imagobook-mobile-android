package it.brancatelli.imagobook.android

sealed class FollowTarget(val path: String) {
    data class Person(val id: String) : FollowTarget("/rest/v1/persons/" + checkedId(id) + "/follow")
    data class Hashtag(val tag: SocialLink.Tag) : FollowTarget("/rest/v1/hashtags/" + tag.name + "/follow")
}

enum class FollowStatus { NONE, PENDING, ACCEPTED }
enum class FollowAction { READ, REQUEST, REMOVE }
enum class FollowIssue { READ, CHANGED, UNCONFIRMED, UNAVAILABLE, REFUSED }

data class FollowState(
    val status: FollowStatus? = null,
    val busy: Boolean = false,
    val issue: FollowIssue? = null,
    val httpStatus: Int? = null
)

// A pending request may have been accepted while the confirmation dialog was open.
// Never re-send a pending request or remove a relationship the user did not confirm.
fun OpenBook.updateFollow(
    session: Session, target: FollowTarget, expected: FollowStatus?, beforeWrite: () -> Unit = {}
): FollowState {
    val current = follow(session, target)
    if (expected == null) return FollowState(current)
    if (current != expected) return FollowState(current, issue = FollowIssue.CHANGED)
    beforeWrite()
    val action = if (current == FollowStatus.NONE) FollowAction.REQUEST else FollowAction.REMOVE
    return FollowState(follow(session, target, action))
}
