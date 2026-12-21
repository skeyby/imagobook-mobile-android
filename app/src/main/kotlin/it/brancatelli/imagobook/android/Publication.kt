package it.brancatelli.imagobook.android

import java.io.File
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

const val PUBLICATIONS = "/rest/v1/postPublication/"

enum class Audience(val wire: String) { PUBLIC("public"), UNLISTED("unlisted"), FOLLOWERS("followers") }

data class Coordinates(val latitude: Double, val longitude: Double) {
    init { require(latitude in -90.0..90.0 && longitude in -180.0..180.0) }
}

data class DraftFile(val file: File, val mime: String, val extension: String) {
    val video get() = mime.startsWith("video/")
}

data class Draft(val media: DraftFile, val caption: String = "", val alt: String = "",
                 val audience: Audience = Audience.PUBLIC, val location: Coordinates? = null) {
    val altLength get() = alt.codePointCount(0, alt.length)
}

sealed interface Publication {
    data object Published : Publication
    data class Accepted(val id: String?) : Publication
    data object Uncertain : Publication
}

enum class UploadIssue { IMPORT, CAMERA, PREFLIGHT, DISABLED, NO_VIDEO, TOO_LARGE, EMAIL, RATE, REFUSED, CHECK, PROCESSING }
class UploadError(val issue: UploadIssue, val status: Int? = null) : Exception()

// Never send the bearer token to a URL supplied by a response.
internal fun Reply.monitorId(instance: HttpUrl): String? {
    val bodyId = runCatching { JSONObject(body).id("postPublicationId") }.getOrNull()
    val fromHeader = location?.let { raw ->
        val id = runCatching { checkedId(raw.substringAfterLast('/')) }.getOrNull()
        id?.takeIf { raw == instance.resolve(PUBLICATIONS + it).toString() }
    }
    if (fromHeader != null && bodyId != null && fromHeader != bodyId) return null
    return bodyId ?: fromHeader
}

internal fun Draft.multipart(limits: JSONObject): MultipartBody {
    fun limit(name: String, nullable: Boolean = false): Long? {
        val value = limits.get(name)
        if (nullable && value === JSONObject.NULL) return null
        require(value is Int || value is Long)
        return (value as Number).toLong().also { require(it >= 0L) }
    }
    val count = limit("maxAttachmentsPerPost")!!
    val image = limit("maxAttachmentBytes")!!
    val video = limit("maxVideoAttachmentBytes", true)
    val total = limit("maxRequestBytes", true)
    require(total != 0L && altLength <= 1000)
    val maximum = if (media.video) video ?: throw UploadError(UploadIssue.NO_VIDEO) else image
    if (count == 0L || maximum == 0L) throw UploadError(UploadIssue.DISABLED)
    if (!media.file.isFile || media.file.length() == 0L) throw UploadError(UploadIssue.IMPORT)
    if (media.file.length() > maximum) throw UploadError(UploadIssue.TOO_LARGE)

    val attachment = JSONObject().put("filePart", "attachment1")
    if (alt.isNotBlank()) attachment.put("mediaAltText", alt)
    val post = JSONObject().put("postContent", caption.ifBlank { "" })
        .put("postVisibility", audience.wire).put("postAttachments", JSONArray().put(attachment))
    location?.let {
        val coordinates = JSONObject().put("locationLatitude", it.latitude).put("locationLongitude", it.longitude)
        post.put("postAttributes", JSONObject().put("postLocation", coordinates))
    }
    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("post", null, post.toString().toRequestBody("application/json".toMediaType()))
        .addFormDataPart("attachment1", "media.${media.extension}", media.file.asRequestBody(media.mime.toMediaType()))
        .build()
    if (total != null && body.contentLength() !in 1..total) throw UploadError(UploadIssue.TOO_LARGE)
    return body
}
