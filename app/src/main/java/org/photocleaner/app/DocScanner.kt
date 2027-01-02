package org.photocleaner.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.photocleaner.app.core.DocContent
import org.photocleaner.app.core.GroupKind
import org.photocleaner.app.core.Matcher
import org.photocleaner.app.core.Pixels
import org.photocleaner.app.core.Signals

/**
 * Documents live outside MediaStore on Android 11+, so the user grants one folder through the
 * system picker and this scans that tree. Nothing is read outside it.
 *
 * Similarity is decided by content: the normalised text for DOCX/TXT and friends, the picture of
 * the first page for PDFs. The file name plays no part in grouping, because a shared name is not
 * proof of sameness and a rename is not proof of difference.
 */
object DocScanner {

    const val TRASH_DIR = ".photocleaner-trash"
    const val PREFS = "pc_docs"
    private const val KEY_TREES = "trees"
    private const val KEY_EXCLUDES = "excludes"

    private val DEFAULT_EXCLUDES = listOf(
        TRASH_DIR, "WhatsApp", "Telegram", "Android/data", ".thumbnails"
    )

    fun trees(ctx: Context): List<String> =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_TREES, emptySet())!!.toList()

    fun addTree(ctx: Context, uri: Uri) {
        val set = trees(ctx).toMutableSet()
        set.add(uri.toString())
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_TREES, set).apply()
    }

    fun exclusions(ctx: Context): List<String> {
        val saved = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_EXCLUDES, emptySet())!!.toList()
        return (DEFAULT_EXCLUDES + saved).distinct()
    }

    fun addExclusion(ctx: Context, name: String) {
        if (name.isBlank()) return
        val set = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_EXCLUDES, emptySet())!!.toMutableSet()
        set.add(name.trim())
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_EXCLUDES, set).apply()
    }

    fun removeExclusion(ctx: Context, name: String) {
        val set = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_EXCLUDES, emptySet())!!.toMutableSet()
        set.remove(name)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putStringSet(KEY_EXCLUDES, set).apply()
    }

    private fun excluded(name: String, rules: List<String>) =
        rules.any { r -> r.isNotBlank() && name.contains(r, ignoreCase = true) }

    private fun readBytes(ctx: Context, uri: Uri, cap: Long): ByteArray? = try {
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val buf = ByteArray(cap.toInt().coerceAtMost(8 * 1024 * 1024))
            var off = 0
            while (off < buf.size) {
                val n = ins.read(buf, off, buf.size - off)
                if (n <= 0) break
                off += n
            }
            buf.copyOf(off)
        }
    } catch (e: Exception) {
        null
    }

    suspend fun scanTree(
        ctx: Context,
        dao: AppDao,
        treeUri: Uri,
        onProgress: (done: Int, total: Int) -> Unit
    ): ScanStats = withContext(Dispatchers.IO) {
        val rules = exclusions(ctx)
        val root = DocumentFile.fromTreeUri(ctx, treeUri)
        val found = ArrayList<DocumentFile>()
        val parents = HashMap<String, String>()

        fun walk(dir: DocumentFile, depth: Int) {
            if (depth > 12) return
            val kids = try {
                dir.listFiles()
            } catch (e: Exception) {
                return
            }
            for (k in kids) {
                val name = k.name ?: continue
                if (excluded(name, rules)) continue
                if (k.isDirectory) walk(k, depth + 1)
                else if (k.isFile) {
                    found.add(k)
                    parents[k.uri.toString()] = dir.uri.toString()
                }
            }
        }
        if (root != null) walk(root, 0)
        onProgress(0, found.size)

        val known = dao.items().filter { it.kind == "doc" }.associateBy { it.uri }
        val out = ArrayList<ScanItem>()
        var reused = 0
        var done = 0
        for (f in found) {
            val uri = f.uri.toString()
            val size = f.length()
            val modified = f.lastModified()
            val prev = known[uri]
            if (prev != null && prev.size == size && prev.modified == modified) {
                out.add(prev)
                reused++
                done++
                continue
            }
            val name = f.name ?: continue
            val ext = DocContent.extensionOf(name)

            var docText: String? = null
            if (size in 1..(20L * 1024 * 1024)) {
                if (ext == "docx") {
                    docText = readBytes(ctx, f.uri, 20L * 1024 * 1024)
                        ?.let { DocContent.docxText(it) }
                        ?.let { DocContent.normalizeText(it) }
                } else if (DocContent.isTextLike(ext)) {
                    docText = readBytes(ctx, f.uri, 5L * 1024 * 1024)
                        ?.toString(Charsets.UTF_8)
                        ?.let { DocContent.normalizeText(it) }
                }
            }

            var pageHash = 0L
            var pageHist: FloatArray? = null
            if (ext == "pdf") {
                val sig = pdfPageSignature(ctx, f.uri)
                if (sig != null) {
                    pageHash = sig.first
                    pageHist = sig.second
                }
            }

            out.add(
                ScanItem(
                    id = (uri.hashCode().toLong() and 0x3FFFFFFFL) + 2_000_000_000L,
                    kind = "doc", uri = uri, name = name,
                    folder = parents[uri] ?: "", size = size, w = 0, h = 0,
                    takenAt = 0, modified = modified, hash = pageHash, hist = pageHist, lum = null,
                    quality = 0.0, qSharp = 0.0, qExposure = 0.0, qResolution = 0.0, qNoise = 0.0,
                    fileHash = null, durationMs = 0, scanId = 0,
                    contentHash = docText?.let { DocContent.sha256(it) },
                    docText = docText?.take(12000)
                )
            )
            done++
            if (done % 10 == 0) onProgress(done, found.size)
        }
        onProgress(found.size, found.size)

        // Byte-identical documents: hash only files whose size appears more than once.
        val sizeCount = out.groupingBy { it.size }.eachCount()
        for (i in out.indices) {
            val it = out[i]
            if ((sizeCount[it.size] ?: 0) < 2) continue
            val h = MediaScanner.sha256(ctx, Uri.parse(it.uri))
            if (h != null) out[i] = it.copy(fileHash = h)
        }

        val alive = out.map { it.uri }.toHashSet()
        val gone = known.keys.filter { it !in alive }
        if (gone.isNotEmpty()) dao.deleteItems(gone.mapNotNull { known[it]?.id })
        for (chunk in out.chunked(40)) dao.putItems(chunk)

        val mediaGroups = Matcher.groups(dao.items().filter { it.kind != "doc" }.map { it.toCore() })
        val rows = ArrayList<GroupRow>()
        for (g in mediaGroups) rows.add(
            GroupRow(
                kind = g.kind.name, bestId = g.bestId, newestId = g.newestId,
                memberIds = g.members.joinToString(",") { it.id.toString() },
                bytes = g.members.sumOf { it.size }, scanId = 0
            )
        )
        rows.addAll(docGroups(out))
        dao.clearGroups()
        dao.putGroups(rows)

        dao.addLog(
            LogRow(
                at = System.currentTimeMillis(), action = "فحص المستندات",
                detail = "اتفحص ${out.size} مستند من ${trees(ctx).size} مجلد",
                bytes = out.sumOf { it.size }
            )
        )
        ScanStats(
            scanned = out.size, total = found.size, bytes = out.sumOf { it.size },
            reused = reused, failed = 0,
            duplicates = rows.count { it.kind == GroupKind.DUPLICATE.name },
            versions = rows.count { it.kind == GroupKind.VERSION.name }
        )
    }

    /**
     * Groups documents by what is inside them:
     * 1. identical bytes -> duplicate;
     * 2. near-identical text -> version (a re-saved or edited copy);
     * 3. near-identical first page picture -> version (PDFs and scans).
     * Names are never used.
     */
    private fun docGroups(items: List<ScanItem>): List<GroupRow> {
        val rows = ArrayList<GroupRow>()
        val byHash = items.filter { it.fileHash != null }.groupBy { it.fileHash!! }
        for ((_, bucket) in byHash) {
            if (bucket.size < 2) continue
            val newest = bucket.maxByOrNull { it.modified }!!
            rows.add(
                GroupRow(
                    kind = GroupKind.DUPLICATE.name,
                    bestId = bucket.first().id, newestId = newest.id,
                    memberIds = bucket.sortedByDescending { it.modified }.joinToString(",") { it.id.toString() },
                    bytes = bucket.sumOf { it.size }, scanId = 0
                )
            )
        }
        val already = byHash.values.filter { it.size > 1 }.flatten().map { it.id }.toHashSet()
        val rest = items.filter { it.id !in already }

        // Text content.
        val withText = rest.filter { !it.docText.isNullOrBlank() }
        val n = withText.size
        if (n > 1) {
            val parent = IntArray(n) { it }
            fun find(x: Int): Int {
                var r = x
                while (parent[r] != r) r = parent[r]
                var c = x
                while (parent[c] != c) {
                    val nx = parent[c]
                    parent[c] = r
                    c = nx
                }
                return r
            }
            for (i in 0 until n) for (j in i + 1 until n) {
                val a = withText[i]
                val b = withText[j]
                if (a.contentHash != null && a.contentHash == b.contentHash) {
                    parent[find(i)] = find(j)
                    continue
                }
                val la = a.docText!!.length
                val lb = b.docText!!.length
                if (minOf(la, lb) < 0.5 * maxOf(la, lb)) continue
                if (DocContent.similarity(a.docText, b.docText) >= DocContent.SIMILARITY_THRESHOLD) {
                    parent[find(i)] = find(j)
                }
            }
            for ((_, idx) in (0 until n).groupBy { find(it) }) {
                if (idx.size < 2) continue
                val bucket = idx.map { withText[it] }
                val newest = bucket.maxByOrNull { it.modified }!!
                rows.add(
                    GroupRow(
                        kind = GroupKind.VERSION.name, bestId = newest.id, newestId = newest.id,
                        memberIds = bucket.sortedByDescending { it.modified }.joinToString(",") { it.id.toString() },
                        bytes = bucket.sumOf { it.size }, scanId = 0
                    )
                )
            }
        }

        // First-page picture, for PDFs and anything without text.
        val pics = rest.filter { it.hash != 0L && it.docText.isNullOrBlank() }
        val m = pics.size
        if (m > 1) {
            val parent = IntArray(m) { it }
            fun find(x: Int): Int {
                var r = x
                while (parent[r] != r) r = parent[r]
                var c = x
                while (parent[c] != c) {
                    val nx = parent[c]
                    parent[c] = r
                    c = nx
                }
                return r
            }
            for (i in 0 until m) for (j in i + 1 until m) {
                val a = pics[i]
                val b = pics[j]
                val hd = Signals.hamming(a.hash, b.hash)
                val layout = if (a.hist != null && b.hist != null) Signals.layoutDistance(a.hist, b.hist) else null
                if (hd <= 8 && (layout == null || layout <= 0.15)) parent[find(i)] = find(j)
            }
            for ((_, idx) in (0 until m).groupBy { find(it) }) {
                if (idx.size < 2) continue
                val bucket = idx.map { pics[it] }
                val newest = bucket.maxByOrNull { it.modified }!!
                rows.add(
                    GroupRow(
                        kind = GroupKind.VERSION.name, bestId = newest.id, newestId = newest.id,
                        memberIds = bucket.sortedByDescending { it.modified }.joinToString(",") { it.id.toString() },
                        bytes = bucket.sumOf { it.size }, scanId = 0
                    )
                )
            }
        }
        return rows
    }

    /** dHash plus colour layout of page one, so a re-exported PDF is recognised by its look. */
    fun pdfPageSignature(ctx: Context, uri: Uri): Pair<Long, FloatArray>? = try {
        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount == 0) null
                else renderer.openPage(0).use { page ->
                    val w = 200
                    val h = maxOf(1, page.height * w / maxOf(1, page.width))
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val px = IntArray(w * h)
                    bmp.getPixels(px, 0, w, 0, 0, w, h)
                    val pixels = Pixels(w, h, px)
                    val sig = Signals.dHash(pixels) to Signals.histogram(pixels)
                    bmp.recycle()
                    sig
                }
            }
        }
    } catch (e: Exception) {
        null
    }
}

/**
 * Documents have no system trash, so deleting means copying the file into a hidden folder inside
 * the same tree and then removing the original. It stays restorable from inside the app, and
 * nothing leaves the device.
 */
object DocTrash {

    fun move(ctx: Context, item: ScanItem): String? = try {
        val src = DocumentFile.fromSingleUri(ctx, Uri.parse(item.uri))
        val parent = item.folder.takeIf { it.isNotBlank() }?.let { DocumentFile.fromTreeUri(ctx, Uri.parse(it)) }
        if (src == null || parent == null) {
            null
        } else {
            val trash = parent.findFile(DocScanner.TRASH_DIR) ?: parent.createDirectory(DocScanner.TRASH_DIR)
            val target = trash?.createFile(src.type ?: "application/octet-stream", src.name ?: "file")
            if (trash == null || target == null) {
                null
            } else {
                var copied = false
                ctx.contentResolver.openInputStream(src.uri)?.use { ins ->
                    ctx.contentResolver.openOutputStream(target.uri)?.use { out ->
                        ins.copyTo(out)
                        copied = true
                    }
                }
                if (!copied) {
                    target.delete()
                    null
                } else if (!src.delete()) {
                    target.delete()
                    null
                } else {
                    target.uri.toString()
                }
            }
        }
    } catch (e: Exception) {
        null
    }

    /** حذف نهائي للمستند من مكانه. بيرجع false لو الصلاحية على المجلد للقراءة بس. */
    fun deleteForever(ctx: Context, item: ScanItem): Boolean = try {
        val f = DocumentFile.fromSingleUri(ctx, Uri.parse(item.uri))
        f != null && f.delete()
    } catch (e: Exception) {
        false
    }

    fun restore(ctx: Context, row: TrashRow): Boolean = try {
        val src = DocumentFile.fromSingleUri(ctx, Uri.parse(row.uri))
        val parent = row.originalPath?.takeIf { it.isNotBlank() }
            ?.let { DocumentFile.fromTreeUri(ctx, Uri.parse(it)) }
        if (src == null || parent == null) {
            false
        } else {
            val target = parent.createFile(src.type ?: "application/octet-stream", row.name)
            if (target == null) {
                false
            } else {
                var copied = false
                ctx.contentResolver.openInputStream(src.uri)?.use { ins ->
                    ctx.contentResolver.openOutputStream(target.uri)?.use { out ->
                        ins.copyTo(out)
                        copied = true
                    }
                }
                if (!copied) {
                    target.delete()
                    false
                } else {
                    src.delete()
                    true
                }
            }
        }
    } catch (e: Exception) {
        false
    }
}
