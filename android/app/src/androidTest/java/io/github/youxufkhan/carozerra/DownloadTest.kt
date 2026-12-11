package io.github.youxufkhan.carozerra

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The APK ships no Pioneer clips: they come from the repository at run time.
 * This proves the whole path once, on a real device image: fetch one clip from
 * GitHub, store it, find it in the library, decode it.
 */
@RunWith(AndroidJUnit4::class)
class DownloadTest {

    @Test
    fun oneClipDownloadsAndDecodes() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ClipLibrary.init(ctx)
        val name = "movie1.lkd"
        ClipLibrary.fileFor(name)?.delete()
        ClipLibrary.refresh()

        assertTrue("download of $name failed", ClipDownloader(ctx).fetchOne(name))

        val file = ClipLibrary.fileFor(name)
        assertNotNull("$name not stored", file)
        assertTrue("$name not listed in the library", name in ClipLibrary.all)
        val clip = LkdDecoder.decode(file!!.readBytes(), name)
        assertEquals(256, clip.width)
        assertEquals(64, clip.height)
        assertTrue("no frames", clip.frames.isNotEmpty())
        android.util.Log.i("DownloadTest", "$name ok: ${file.length()} bytes, ${clip.frames.size} frames")
    }
}
