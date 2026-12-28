package it.brancatelli.imagobook.android

import java.io.IOException
import okhttp3.Call
import okhttp3.RequestBody
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSink
import okio.buffer

internal data class UploadProgress(val bytes: Long, val total: Long) {
    val fraction get() = if (bytes == total) 1f else (bytes.toDouble() / total).toFloat().coerceAtMost(.999999f)
}

// One instance per attempt. Once the POST is handed to the transport only a
// definitive response can rule out a duplicate, even if the user pressed Stop.
internal class Upload(private val report: (UploadProgress) -> Unit) {
    private var call: Call? = null
    private var started = false
    @Volatile private var stopped = false

    @Synchronized fun begin(): Boolean {
        if (stopped || started) return false
        started = true
        return true
    }

    @Synchronized fun attach(value: Call) {
        call = value
        if (stopped) value.cancel()
    }

    // Returns true only if cancellation prevented dispatch.
    @Synchronized fun stop(): Boolean {
        stopped = true
        call?.cancel()
        return !started
    }

    fun tracking(body: RequestBody): RequestBody = object : RequestBody() {
        override fun isOneShot() = true
        override fun contentType() = body.contentType()
        override fun contentLength() = body.contentLength()

        override fun writeTo(sink: BufferedSink) {
            val total = contentLength()
            var bytes = 0L
            var last = 0L
            report(UploadProgress(0, total))
            val counted = object : ForwardingSink(sink) {
                override fun write(source: Buffer, byteCount: Long) {
                    if (stopped || byteCount > total - bytes) throw IOException()
                    super.write(source, byteCount)
                    bytes += byteCount
                    if (bytes == total || bytes - last >= maxOf(1, total / 200)) {
                        report(UploadProgress(bytes, total))
                        last = bytes
                    }
                }
            }.buffer()
            body.writeTo(counted)
            counted.emit()
            if (bytes != total) throw IOException()
        }
    }
}
