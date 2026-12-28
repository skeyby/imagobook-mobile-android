package it.brancatelli.imagobook.android

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.os.Build
import androidx.core.graphics.createBitmap
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.size.pxOrElse
import java.nio.ByteBuffer
import kotlin.math.roundToInt
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.ByteString.Companion.encodeUtf8
import org.aomedia.avif.android.AvifDecoder

// Android's AVIF codec can treat full-range GBR planes as YUV. Only intercept
// still AVIF with an explicit identity matrix and known BT.2020 transfer.
internal object IdentityAvif : Decoder.Factory {
    // libavif decodes full-resolution planes even for a small requested bitmap.
    private val decodeSlot = Semaphore(1)
    private val brand = "ftypavif".encodeUtf8()

    // Only inspect bounded ISO BMFF metadata. Never match bytes in a compressed frame.
    private fun ByteBuffer.box(type: String): ByteBuffer? {
        val expected = ByteBuffer.wrap(type.toByteArray()).int
        while (remaining() >= 8) {
            val size = int
            val name = int
            if (size < 8 || size - 8 > remaining()) return null
            if (name == expected) {
                val payload = slice().apply { limit(size - 8) }
                position(position() + size - 8)
                return payload
            }
            position(position() + size - 8)
        }
        return null
    }

    override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? {
        if (Build.VERSION.SDK_INT < 34) return null
        val source = result.source.source()
        if (!source.rangeEquals(4, brand)) return null
        val header = source.peek()
        header.request(65536)
        val color = identityColor(header.buffer.readByteArray()) ?: return null
        return Decoder {
            decodeSlot.withPermit { decode(result, options, color) }
        }
    }

    @androidx.annotation.RequiresApi(34)
    internal fun identityColor(header: ByteArray): ColorSpace.Named? {
        val meta = ByteBuffer.wrap(header).box("meta") ?: return null
        if (meta.remaining() < 4) return null
        meta.position(4) // FullBox version and flags
        val properties = meta.box("iprp")?.box("ipco") ?: return null
        // The JNI bitmap API does not apply container transforms. Leave those
        // and ambiguous item associations to the platform decoder.
        for (transform in listOf("irot", "imir", "clap")) {
            if (properties.duplicate().box(transform) != null) return null
        }
        val profile = properties.box("colr") ?: return null
        if (properties.box("colr") != null) return null
        if (profile.remaining() != 11 || profile.int != 0x6e636c78 || profile.short.toInt() != 9) return null
        val color = when (profile.short.toInt()) {
            16 -> ColorSpace.Named.BT2020_PQ
            18 -> ColorSpace.Named.BT2020_HLG
            else -> return null
        }
        if (profile.short.toInt() != 0 || profile.get().toInt() != -128) return null
        return color
    }

    private fun decode(result: SourceFetchResult, options: Options, color: ColorSpace.Named): DecodeResult {
        val source = result.source.source()
        if (source.request(PHOTO_BYTES + 1)) throw PhotoTooLarge()
        val data = ByteBuffer.allocateDirect(source.buffer.size.toInt())
        while (data.hasRemaining()) check(source.read(data) > 0)
        data.flip()
        val decoder = requireNotNull(AvifDecoder.create(data, 2))
        return try {
            val w = decoder.width
            val h = decoder.height
            require(w > 0 && h > 0 && w.toLong() * h <= 32_000_000 && decoder.frameCount == 1)
            val ratio = minOf(1.0, options.size.width.pxOrElse { 4096 }.toDouble() / w,
                options.size.height.pxOrElse { 4096 }.toDouble() / h, 4096.0 / maxOf(w, h))
            val bitmap = createBitmap((w * ratio).roundToInt().coerceAtLeast(1),
                (h * ratio).roundToInt().coerceAtLeast(1), Bitmap.Config.RGBA_F16, decoder.alphaPresent,
                ColorSpace.get(color))
            check(decoder.nextFrame(bitmap) == 0)
            DecodeResult(bitmap.asImage(), ratio < 1)
        } finally {
            decoder.release()
        }
    }
}
