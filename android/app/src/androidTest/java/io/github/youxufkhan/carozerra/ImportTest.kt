package io.github.youxufkhan.carozerra

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A folder standing in for a USB drive: one valid clip in a subfolder, one
 * broken file. Import must install the valid one (as "Importados", since its
 * name is not in the catalog) and skip the broken one.
 */
@RunWith(AndroidJUnit4::class)
class ImportTest {

    @Test
    fun importsValidClipsFromAFolderAndSkipsBrokenOnes() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        ClipLibrary.init(ctx)
        val usb = File(ctx.cacheDir, "usb-fake").apply { deleteRecursively(); mkdirs() }
        val sub = File(usb, "temas/anos2000").apply { mkdirs() }
        ctx.assets.open("clips/${ClipLibrary.TEST_CLIP}").use { input ->
            File(sub, "meu_tema.lkd").outputStream().use { input.copyTo(it) }
        }
        File(usb, "quebrado.lkd").writeText("isto não é um clipe")
        File(ctx.filesDir, "clips/meu_tema.lkd").delete()

        val latch = CountDownLatch(1)
        var result: ClipImporter.Result? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ClipImporter(ctx).fromDirectory(usb, {}) { r -> result = r; latch.countDown() }
        }
        assertTrue("import did not finish", latch.await(20, TimeUnit.SECONDS))

        assertEquals(1, result!!.installed)
        assertEquals(1, result!!.skipped)
        assertTrue("meu_tema.lkd not in library", "meu_tema.lkd" in ClipLibrary.all)
        assertEquals(ClipLibrary.IMPORTED_CATEGORY, ClipLibrary.categoryOf("meu_tema.lkd"))
        assertTrue(!File(ctx.filesDir, "clips/quebrado.lkd").exists())
    }
}
