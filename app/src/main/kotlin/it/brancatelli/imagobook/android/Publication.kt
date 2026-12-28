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

data class DraftItem(val media: DraftFile, val alt: String = "") {
    val altLength get() = alt.codePointCount(0, alt.length)
}

data class Draft(
    val items: List<DraftItem>,
    val index: Int = 0,
    val caption: String = "",
    val audience: Audience = Audience.PUBLIC,
    val location: Coordinates? = null,
    val sensitive: Boolean = false,
    val reason: String = "",
    val version: String? = null
) {
    constructor(media: DraftFile) : this(listOf(DraftItem(media)))

    init {
        require(index in items.indices && items.distinctBy { it.media.file }.size == items.size)
    }

    val selected get() = items[index]
    val media get() = selected.media
    val reasonLength get() = reason.trim().run { codePointCount(0, length) }
    val invalidAlt get() = items.indexOfFirst { it.altLength > 1000 }
    val valid get() = invalidAlt < 0 && (!sensitive || reasonLength <= 255)

    fun describe(text: String) = copy(items = items.toMutableList().apply {
        this[index] = selected.copy(alt = text)
    })

    fun move(delta: Int): Draft {
        val target = index + delta
        if (target !in items.indices) return this
        return copy(items = items.toMutableList().apply { add(target, removeAt(index)) }, index = target)
    }

    fun without(file: File): Draft {
        val position = items.indexOfFirst { it.media.file == file }
        if (items.size == 1 || position < 0) return this
        val remaining = items.filterNot { it.media.file == file }
        return copy(items = remaining, index = if (position < index) index - 1 else minOf(index, remaining.lastIndex))
    }
}

sealed interface Publication {
    data object Published : Publication
    data class Accepted(val id: String?) : Publication
    data object Uncertain : Publication
}

enum class UploadIssue { FULL, IMPORT, CAMERA, PREFLIGHT, DISABLED, NO_VIDEO, TOO_LARGE, EMAIL, RATE, REFUSED, CHECK, PROCESSING }
class UploadError(val issue: UploadIssue, val status: Int? = null) : Exception()

// Never send the bearer token to a URL supplied by a response.
internal fun Reply.monitorId(instance: HttpUrl): String? {
    val bodyId = runCatching { JSONObject(body).id("postPublicationId") }.getOrNull()
    val fromHeader = location?.let { raw ->
        val id = runCatching { checkedId(raw.substringAfterLast('/')) }.getOrNull()
        id?.takeIf { raw == instance.resolve(PUBLICATIONS + it).toString() }
    }
    if (location != null && (fromHeader == null || bodyId != null && fromHeader != bodyId)) return null
    return bodyId ?: fromHeader
}

internal class UploadLimits(private val limits: JSONObject) {
    private fun limit(name: String, nullable: Boolean = false): Long? {
        val value = limits.get(name)
        if (nullable && value === JSONObject.NULL) return null
        require(value is Int || value is Long)
        return (value as Number).toLong().also { require(it >= 0L) }
    }
    val count = limit("maxAttachmentsPerPost")!!
    val image = limit("maxAttachmentBytes")!!
    val video = limit("maxVideoAttachmentBytes", true)
    val total = limit("maxRequestBytes", true)

    init { require(total != 0L) }

    fun validateCount(size: Long) {
        if (count == 0L) throw UploadError(UploadIssue.DISABLED)
        if (size > count) throw UploadError(UploadIssue.FULL)
    }

    fun remaining(existing: Int): Int {
        validateCount(existing + 1L)
        return (count - existing).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun validate(media: DraftFile) {
        val maximum = if (media.video) video?.takeIf { it > 0 } ?: throw UploadError(UploadIssue.NO_VIDEO) else image
        if (maximum == 0L) throw UploadError(UploadIssue.DISABLED)
        if (!media.file.isFile || media.file.length() == 0L) throw UploadError(UploadIssue.IMPORT)
        if (media.file.length() > maximum) throw UploadError(UploadIssue.TOO_LARGE)
    }
}

internal fun Draft.multipart(limits: JSONObject): MultipartBody {
    val policy = UploadLimits(limits)
    require(valid)
    policy.validateCount(items.size.toLong())
    val attachments = JSONArray()
    val generator = JSONObject().put("name", "ImagoBook").put("platform", "Android")
    version?.trim()?.takeIf { it.codePointCount(0, it.length) in 1..32 }?.let { generator.put("version", it) }
    val post = JSONObject().put("postContent", caption.ifBlank { "" })
        .put("postGenerator", generator).put("postVisibility", audience.wire).put("postAttachments", attachments)
    if (sensitive) {
        post.put("postCW", true)
        if (reason.isNotBlank()) post.put("postCWText", reason.trim())
    }
    items.forEachIndexed { i, item ->
        policy.validate(item.media)
        val attachment = JSONObject().put("filePart", "attachment${i + 1}")
        if (item.alt.isNotEmpty()) attachment.put("mediaAltText", item.alt)
        attachments.put(attachment)
    }
    location?.let {
        val coordinates = JSONObject().put("locationLatitude", it.latitude).put("locationLongitude", it.longitude)
        post.put("postAttributes", JSONObject().put("postLocation", coordinates))
    }
    val body = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("post", null, post.toString().toRequestBody("application/json".toMediaType()))
        .apply {
            items.forEachIndexed { i, item ->
                val media = item.media
                addFormDataPart("attachment${i + 1}", "media${i + 1}.${media.extension}",
                    media.file.asRequestBody(media.mime.toMediaType()))
            }
        }.build()
    if (policy.total != null && body.contentLength() !in 1..policy.total) throw UploadError(UploadIssue.TOO_LARGE)
    return body
}
