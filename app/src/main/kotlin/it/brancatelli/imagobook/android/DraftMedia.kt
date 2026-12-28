package it.brancatelli.imagobook.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.location.LocationManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import androidx.core.location.LocationManagerCompat
import java.io.File
import java.io.InputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

internal fun Context.draftFolder() = File(cacheDir, "post-drafts")

internal fun Context.draftTemp(suffix: String) = File.createTempFile("post-", suffix, draftFolder().apply { mkdirs() })

// Always work on a private copy. Never edit the original or trust a picker-supplied filename.
internal fun Context.importMedia(uri: Uri): DraftFile {
    require(uri.scheme == "content")
    return requireNotNull(contentResolver.openInputStream(uri)).use { copyMedia(it) }
}

internal fun Context.copyMedia(input: InputStream): DraftFile {
    val file = draftTemp(".media")
    try {
        file.outputStream().use { output -> input.copyTo(output) }
        return prepareMedia(file)
    } catch (e: Exception) {
        file.delete()
        throw e
    }
}

internal fun Context.prepareMedia(file: File): DraftFile {
    require(file.parentFile == draftFolder() && file.length() > 0)
    val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, info)
    when (info.outMimeType) {
        "image/jpeg" -> return DraftFile(file, "image/jpeg", "jpg")
        "image/avif" -> return DraftFile(file, "image/avif", "avif")
        "image/png" -> return DraftFile(file, "image/png", "png")
        "image/webp" -> return DraftFile(file, "image/webp", "webp")
        "image/gif" -> return DraftFile(file, "image/gif", "gif")
        "image/heic", "image/heif" -> {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, header, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val pixels = header.size.width.toLong() * header.size.height
                val budget = minOf(16_000_000L, Runtime.getRuntime().maxMemory() / 16)
                if (pixels > budget) {
                    val scale = kotlin.math.sqrt(budget.toDouble() / pixels)
                    decoder.setTargetSize((header.size.width * scale).toInt().coerceAtLeast(1),
                        (header.size.height * scale).toInt().coerceAtLeast(1))
                }
            }
            try {
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 94, it)) }
            } finally { bitmap.recycle() }
            return DraftFile(file, "image/jpeg", "jpg")
        }
    }
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(file.path)
        require(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
        val type = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
        val extension = when (type) {
            "video/mp4" -> "mp4"
            "video/quicktime" -> "mov"
            "video/webm" -> "webm"
            "video/3gpp" -> "3gp"
            "video/x-matroska" -> "mkv"
            else -> throw IllegalArgumentException()
        }
        return DraftFile(file, type, extension)
    } finally { reader.release() }
}

@SuppressLint("MissingPermission") // Called only after the user grants coarse location.
internal suspend fun Context.currentCityCoordinates(): Coordinates? = withTimeoutOrNull(15_000) {
    val manager = getSystemService(LocationManager::class.java) ?: return@withTimeoutOrNull null
    val network = manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    val provider = when {
        !network && manager.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
        Build.VERSION.SDK_INT >= 31 && manager.isProviderEnabled(LocationManager.FUSED_PROVIDER) ->
            LocationManager.FUSED_PROVIDER
        network -> LocationManager.NETWORK_PROVIDER
        else -> return@withTimeoutOrNull null
    }
    suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        LocationManagerCompat.getCurrentLocation(manager, provider, signal, mainExecutor) { location ->
            continuation.resume(location?.let { Coordinates(it.latitude, it.longitude) })
        }
    }
}
