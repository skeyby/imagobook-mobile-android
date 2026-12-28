package it.brancatelli.imagobook.android

import org.junit.Test
import org.junit.Assert.*
import org.json.JSONObject
import okio.Buffer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

class PhotoTest {
    @Test fun boundsAndUnitFormatting() {
        val exif = JSONObject("""{"iso":"ISO 200","make":"Nikon","model":"NIKON Z","focalLength":"35 mm",
            "fNumber":"2","exposureTime":"1/60","flash":{},"lensMake":"bad\nvalue"}""").exif()
        assertEquals("35 mm · f/2 · 1/60 s · ISO 200", exif.settings)
        assertEquals("NIKON Z", exif.camera)
        assertNull(exif.lens)
        assertNull(exif.flash)
        val frame = Size(100f, 50f)
        val zoom = Magnification().move(frame, Offset.Zero, Offset(500f, -250f), 8f)
        assertEquals(Magnification(6f, Offset(250f, -125f)), zoom)
        assertEquals(1f, zoom.move(frame, Offset.Zero, Offset.Zero, .1f).scale)
    }

    @Test fun nestedAndRestrictedQuotesAreDropped() {
        val original = javaClass.getResource("/fixtures/post-created.json")!!.readText()
        val quote = JSONObject(original).put("postId", "01900000-0000-7000-8000-000000000033")
            .put("postVisibility", "unlisted").put("postQuotedPost", JSONObject(original))
        val post = JSONObject(original).put("postQuotedPost", quote)
        assertNull(decodePost(post).quote!!.quote)
        quote.put("postVisibility", "direct")
        assertNull(decodePost(post).quote)
        post.put("postQuotedPost", JSONObject())
        assertNull(decodePost(post).quote)
    }

    @Test fun chunkedImageHasAHardLimit() {
        val source = PhotoSource(Buffer().writeUtf8("12345"), 4)
        assertEquals(4L, source.read(Buffer(), 4))
        assertThrows(PhotoTooLarge::class.java) { source.read(Buffer(), 1) }
    }
}
