package it.brancatelli.imagobook.android

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal class CodeExpired : Exception()
internal class LastAdministrator : Exception()
internal class DeletionUnsupported : Exception()

internal fun validDeletionCode(value: String) = value.length == 8 && value.all { it in '0'..'9' }

// Hold only an in-memory reference to the session that requested the code.
// Even a refresh that happens to return the same token invalidates this challenge.
internal class DeletionChallenge private constructor(
    private val session: Session, val deadline: Long, private val elapsed: () -> Long
) {
    private var consumed = false

    companion object {
        const val LIFETIME = 600_000L
        fun request(api: OpenBook, auth: Session, now: Long, elapsed: () -> Long): DeletionChallenge {
            val remaining = minOf(LIFETIME, auth.expires - now - 60_000L)
            if (remaining <= 0) throw CodeExpired()
            val challenge = DeletionChallenge(auth, elapsed() + remaining, elapsed)
            api.deletionRequest(auth, null)
            if (challenge.remaining() <= 0) throw CodeExpired()
            return challenge
        }
    }

    fun remaining() = (deadline - elapsed()).coerceAtLeast(0L)

    @Synchronized
    fun confirm(api: OpenBook, auth: Session, code: String, now: Long) {
        require(validDeletionCode(code))
        if (consumed || auth !== session || remaining() <= 0 || auth.expires <= now + 60_000L) {
            consumed = true
            throw CodeExpired()
        }
        consumed = true
        try {
            api.deletionRequest(auth, code)
        } catch (e: Failure) {
            if (e.status == 422 || e.status == 429) consumed = false
            throw e
        }
    }
}

private fun OpenBook.deletionRequest(auth: Session, code: String?) {
    val path = if (code == null) "/rest/v1/me/delete/code" else "/rest/v1/me/delete"
    val body = if (code == null) ByteArray(0).toRequestBody()
        else JSONObject().put("confirmationCode", code).toString().toRequestBody("application/json".toMediaType())
    val request = authenticated(auth.instance.resolve(path)!!, auth).post(body).build()
    val reply = try { transport.send(request) }
    catch (e: java.util.concurrent.CancellationException) { throw e }
    catch (_: Exception) { throw WriteUnconfirmed() }
    when (reply.status) {
        204 -> return
        401 -> throw Failure(Problem.SESSION)
        404, 405, 501 -> throw DeletionUnsupported()
        422 -> {
            if (runCatching { JSONObject(reply.body).optJSONObject("errors")?.has("account") }.getOrNull() == true)
                throw LastAdministrator()
            throw Failure(Problem.SERVER, 422)
        }
        400, 403, 409, 415, 429 -> throw Failure(Problem.SERVER, reply.status)
        else -> throw WriteUnconfirmed()
    }
}
