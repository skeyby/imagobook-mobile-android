package it.brancatelli.imagobook.android

import android.content.ContentValues
import android.graphics.Bitmap
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry

// Opt in only on a dedicated emulator. Screens are populated by simulated transports.
internal fun snapshot(name: String) {
    if (InstrumentationRegistry.getArguments().getString("screens") != "true") return
    val test = InstrumentationRegistry.getInstrumentation()
    test.waitForIdleSync()
    val bitmap = requireNotNull(test.uiAutomation.takeScreenshot())
    val resolver = test.targetContext.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ImagoTests")
    }
    val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    requireNotNull(resolver.openOutputStream(uri)).use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    bitmap.recycle()
}
