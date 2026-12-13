package io.github.youxufkhan.carozerra

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The clips this device actually has. The APK ships only [TEST_CLIP], an original
 * test pattern; the Pioneer clips are fetched on request from the upstream
 * repository by [ClipDownloader] and kept in the app's private storage.
 * [ClipCatalog] stays the master list of names and categories.
 */
object ClipLibrary {

    const val TEST_CLIP = "teste.lkd"
    private const val TEST_CATEGORY = "Teste"
    /** Clips installed from a disk whose names are not in the upstream catalog. */
    const val IMPORTED_CATEGORY = "Importados"

    private var dir: File? = null
    private var present: Set<String> = emptySet()

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "clips").apply { mkdirs() }
        refresh()
    }

    fun refresh() {
        present = dir?.listFiles { f -> f.name.endsWith(".lkd") }?.map { it.name }?.toSet() ?: emptySet()
    }

    fun fileFor(name: String): File? = dir?.let { File(it, name) }?.takeIf { it.isFile }

    val downloadedCount: Int get() = ClipCatalog.all.count { it in present }

    /** Every installed clip except the built-in test pattern, catalogued or not. */
    val installedCount: Int get() = present.count { it != TEST_CLIP }

    val categories: List<Category>
        get() = listOf(Category(TEST_CATEGORY, listOf(TEST_CLIP))) +
            ClipCatalog.categories.map { c -> Category(c.name, c.clips.filter { it in present }) }
                .filter { it.clips.isNotEmpty() } +
            listOf(Category(IMPORTED_CATEGORY, present.filter { it !in ClipCatalog.all && it != TEST_CLIP }.sorted()))
                .filter { it.clips.isNotEmpty() }

    val all: List<String> get() = categories.flatMap { it.clips }

    fun categoryOf(name: String): String =
        categories.firstOrNull { name in it.clips }?.name ?: ""

    /** The faceplate photo, downloaded with the clips. Null until then. */
    fun faceplateFile(ctx: Context): File? =
        File(ctx.filesDir, "pioneer.png").takeIf { it.isFile }
}

/** Fetches the clips and the faceplate photo from a GitHub repository's raw files. */
class ClipDownloader(private val ctx: Context) {

    @Volatile var running = false
        private set

    /**
     * [onProgress] gets (done, total, failed) on the main thread; [onDone] gets
     * the number of files that could not be fetched.
     */
    fun start(
        repo: String = DEFAULT_REPO,
        onProgress: (Int, Int, Int) -> Unit,
        onDone: (Int) -> Unit,
    ) {
        if (running) return
        running = true
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val base = "https://raw.githubusercontent.com/$repo/main/assets"
            val clipsDir = File(ctx.filesDir, "clips").apply { mkdirs() }
            val jobs = ClipCatalog.all.map { "$base/clips/$it" to File(clipsDir, it) } +
                listOf("$base/pioneer.png" to File(ctx.filesDir, "pioneer.png"))
            var done = 0; var failed = 0
            for ((url, target) in jobs) {
                if (!target.isFile || target.length() == 0L) {
                    if (!fetch(url, target)) failed++
                }
                done++
                val d = done; val f = failed
                main.post { onProgress(d, jobs.size, f) }
            }
            ClipLibrary.refresh()
            running = false
            val f = failed
            main.post { onDone(f) }
        }.start()
    }

    /** Blocking fetch of one clip into the library. Used by the download self-test. */
    fun fetchOne(name: String, repo: String = DEFAULT_REPO): Boolean {
        val clipsDir = File(ctx.filesDir, "clips").apply { mkdirs() }
        val ok = fetch("https://raw.githubusercontent.com/$repo/main/assets/clips/$name", File(clipsDir, name))
        ClipLibrary.refresh()
        return ok
    }

    private fun fetch(url: String, target: File): Boolean = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.instanceFollowRedirects = true
        if (c.responseCode != 200) { c.disconnect(); false } else {
            val tmp = File(target.parentFile, target.name + ".part")
            c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            c.disconnect()
            // Only a file that decodes counts: a captive-portal page must not land as a clip.
            if (target.name.endsWith(".lkd")) LkdDecoder.decode(tmp.readBytes(), target.name)
            tmp.renameTo(target)
        }
    } catch (e: Throwable) {
        android.util.Log.w("ClipDownloader", "failed $url", e)
        File(target.parentFile, target.name + ".part").delete()
        false
    }

    companion object {
        const val DEFAULT_REPO = "youxufkhan/carozerra"
    }
}
