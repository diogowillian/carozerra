package io.github.youxufkhan.carozerra

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import java.io.File
import java.io.InputStream

/**
 * Installs clips from an external disk (USB pendrive, HDD, SD card). Every
 * `.lkd` found under the chosen folder is checked by decoding it, then copied
 * into the library; a `pioneer.png` found there becomes the faceplate.
 *
 * Two ways in: a folder the person picks in the system picker (works on any
 * Android 10+ with a USB drive mounted), or, where the head unit has no
 * picker, a direct scan of the mounted volumes under /storage and /mnt.
 */
class ClipImporter(private val ctx: Context) {

    data class Result(val installed: Int, val skipped: Int, val faceplate: Boolean)

    @Volatile var running = false
        private set

    private val main = Handler(Looper.getMainLooper())

    /** Scan a folder chosen with ACTION_OPEN_DOCUMENT_TREE. */
    fun fromTree(tree: Uri, onProgress: (String) -> Unit, onDone: (Result) -> Unit) =
        run(onDone) { sink ->
            val root = DocumentsContract.buildDocumentUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree)
            )
            walkTree(tree, DocumentsContract.getDocumentId(root), 0, sink, onProgress)
        }

    /** Scan mounted volumes directly (needs READ_EXTERNAL_STORAGE). */
    fun fromMountedVolumes(onProgress: (String) -> Unit, onDone: (Result) -> Unit) =
        run(onDone) { sink ->
            for (root in mountedRoots()) walkFiles(root, 0, sink, onProgress)
        }

    /** Scan one folder on disk (also used by the import self-test). */
    fun fromDirectory(dir: File, onProgress: (String) -> Unit, onDone: (Result) -> Unit) =
        run(onDone) { sink -> walkFiles(dir, 0, sink, onProgress) }

    /** Volumes that look like removable disks, skipping the internal "emulated" one. */
    fun mountedRoots(): List<File> {
        val roots = ArrayList<File>()
        File("/storage").listFiles()?.filter {
            it.isDirectory && it.name != "emulated" && it.name != "self" && it.canRead()
        }?.let(roots::addAll)
        listOf("/mnt/usb_storage", "/mnt/media_rw", "/mnt/usbhost", "/mnt/udisk", "/mnt/sdcard2")
            .map(::File).filter { it.isDirectory && it.canRead() }.let(roots::addAll)
        return roots.distinctBy { it.canonicalPath }
    }

    // ---- internals -------------------------------------------------------

    private class Sink(val ctx: Context) {
        var installed = 0; var skipped = 0; var faceplate = false

        fun take(name: String, open: () -> InputStream?) {
            val lower = name.lowercase()
            when {
                lower.endsWith(".lkd") -> {
                    val bytes = open()?.use { it.readBytes() } ?: run { skipped++; return }
                    // Only a file that decodes is installed.
                    try { LkdDecoder.decode(bytes, name) } catch (e: Throwable) { skipped++; return }
                    val dir = File(ctx.filesDir, "clips").apply { mkdirs() }
                    val tmp = File(dir, "$name.part")
                    tmp.writeBytes(bytes)
                    if (tmp.renameTo(File(dir, name))) installed++ else { tmp.delete(); skipped++ }
                }
                lower == "pioneer.png" -> {
                    val bytes = open()?.use { it.readBytes() } ?: return
                    val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    if (opts.outWidth > 0) {
                        File(ctx.filesDir, "pioneer.png").writeBytes(bytes)
                        faceplate = true
                    }
                }
            }
        }
    }

    private fun run(onDone: (Result) -> Unit, body: (Sink) -> Unit) {
        if (running) return
        running = true
        Thread {
            val sink = Sink(ctx)
            try { body(sink) } catch (e: Throwable) {
                android.util.Log.w("ClipImporter", "import failed", e)
            }
            ClipLibrary.refresh()
            running = false
            val r = Result(sink.installed, sink.skipped, sink.faceplate)
            main.post { onDone(r) }
        }.start()
    }

    private fun walkTree(tree: Uri, docId: String, depth: Int, sink: Sink, onProgress: (String) -> Unit) {
        if (depth > MAX_DEPTH) return
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val entries = ArrayList<Triple<String, String, String>>()
        ctx.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) entries.add(Triple(c.getString(0), c.getString(1) ?: "", c.getString(2) ?: ""))
        }
        for ((id, name, mime) in entries) {
            if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                walkTree(tree, id, depth + 1, sink, onProgress)
            } else if (wanted(name)) {
                report(onProgress, sink, name)
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                sink.take(name) { ctx.contentResolver.openInputStream(uri) }
            }
        }
    }

    private fun walkFiles(dir: File, depth: Int, sink: Sink, onProgress: (String) -> Unit) {
        if (depth > MAX_DEPTH) return
        for (f in dir.listFiles() ?: return) {
            if (f.isDirectory) {
                if (!f.name.startsWith(".") && f.name != "Android") walkFiles(f, depth + 1, sink, onProgress)
            } else if (wanted(f.name)) {
                report(onProgress, sink, f.name)
                sink.take(f.name) { f.inputStream() }
            }
        }
    }

    private fun wanted(name: String): Boolean {
        val l = name.lowercase()
        return l.endsWith(".lkd") || l == "pioneer.png"
    }

    private fun report(onProgress: (String) -> Unit, sink: Sink, name: String) {
        val n = sink.installed
        main.post { onProgress("Instalando $name ($n instalados)") }
    }

    companion object {
        const val MAX_DEPTH = 6
    }
}
