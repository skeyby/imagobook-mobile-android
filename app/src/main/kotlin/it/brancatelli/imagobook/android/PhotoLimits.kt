package it.brancatelli.imagobook.android

import java.io.IOException
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer

internal const val PHOTO_BYTES = 64L * 1024 * 1024
internal class PhotoTooLarge : IOException()
internal fun Throwable.isOversized() = generateSequence(this) { it.cause }.take(12).any { it is PhotoTooLarge }

internal class PhotoSource(source: Source, private var remaining: Long = PHOTO_BYTES) : ForwardingSource(source) {
    override fun read(sink: Buffer, byteCount: Long): Long {
        val n = super.read(sink, minOf(byteCount, remaining + 1))
        if (n > remaining) throw PhotoTooLarge()
        if (n > 0) remaining -= n
        return n
    }
}

// Separate from both the authenticated API and streaming video.
internal fun photoClient() = OkHttpClient.Builder().apply {
    dispatcher(okhttp3.Dispatcher().apply { maxRequests = 4; maxRequestsPerHost = 3 })
    addInterceptor { chain ->
        val response = chain.proceed(chain.request())
        val body = response.body
        if (body.contentLength() > PHOTO_BYTES) {
            response.close()
            throw PhotoTooLarge()
        }
        val bounded = PhotoSource(body.source()).buffer().asResponseBody(body.contentType(), body.contentLength())
        response.newBuilder().body(bounded).build()
    }
}.build()
