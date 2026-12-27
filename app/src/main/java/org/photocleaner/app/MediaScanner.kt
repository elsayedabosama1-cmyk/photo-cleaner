package org.photocleaner.app

import android.content.Context
import android.graphics.Bitmap
import android.media.ExifInterface
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.photocleaner.app.core.GroupKind
import org.photocleaner.app.core.Item
import org.photocleaner.app.core.Matcher
import org.photocleaner.app.core.Pixels
import org.photocleaner.app.core.Quality
import org.photocleaner.app.core.QualityScorer
import org.photocleaner.app.core.Signals
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * What the scan can say before it decodes a single picture: counts and bytes straight from the
 * media database, plus the byte-identical twins found by hashing only the sizes that repeat.
 * The screen shows these while the slow pass runs, so the user never looks at an empty app.
 */
data class QuickStats(
    val images: Int,
    val imageBytes: Long,
    val screenshots: Int,
    val screenshotBytes: Long,
    val bigVideos: Int,
    val bigVideoBytes: Long,
    val exactDupFiles: Int,
    val exactDupBytes: Long
)

data class ScanStats(
    val scanned: Int,
    val total: Int,
    val bytes: Long,
    val reused: Int,
    val failed: Int,
    val duplicates: Int,
    val versions: Int
)

object MediaScanner {

    private const val THUMB = 320
    private const val BATCH = 40

    private fun uriOf(id: Long): Uri =
        android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)

    /** Reads every picture's metadata, then analyses only the ones not already in the database. */
    suspend fun scanImages(
        ctx: Context,
        dao: AppDao,
        onProgress: (done: Int, total: Int) -> Unit,
        onQuick: (QuickStats) -> Unit = {}
    ): ScanStats = withContext(Dispatchers.IO) {
        val proj = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.DATE_TAKEN,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        )
        data class Meta(val id: Long, val name: String, val size: Long, val w: Int, val h: Int, val taken: Long, val modified: Long, val folder: String)

        val metas = ArrayList<Meta>()
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null,
            MediaStore.Images.Media.DATE_MODIFIED + " DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                metas.add(
                    Meta(
                        c.getLong(0), c.getString(1) ?: "", c.getLong(2), c.getInt(3), c.getInt(4),
                        c.getLong(5), c.getLong(6) * 1000L, c.getString(7) ?: ""
                    )
                )
            }
        }
        val startedAt = System.currentTimeMillis()

        // What needs no pixels: a screenshot is named or filed as one, a video's size is in its
        // row, and a byte-identical twin is found by hashing only the file sizes that repeat.
        // Published before the slow pass, so the first seconds already show real numbers.
        val shotsByName = metas.filter { looksNamedScreenshot(it.name, it.folder) }
        val sizeCount = metas.groupingBy { it.size }.eachCount()
        val sameSize = metas.filter { (sizeCount[it.size] ?: 0) > 1 }
        val quickHash = HashMap<Long, String?>()
        for (m in sameSize) quickHash[m.id] = sha256(ctx, uriOf(m.id))
        val byHash = HashMap<String, ArrayList<Meta>>()
        for (m in sameSize) {
            val h = quickHash[m.id] ?: continue
            byHash.getOrPut(h) { ArrayList() }.add(m)
        }
        var quickDupFiles = 0
        var quickDupBytes = 0L
        for (g in byHash.values) if (g.size > 1) {
            quickDupFiles += g.size
            quickDupBytes += g.sumOf { it.size }
        }
        val bigVideos = bigVideoCount(ctx)
        onQuick(
            QuickStats(
                images = metas.size, imageBytes = metas.sumOf { it.size },
                screenshots = shotsByName.size, screenshotBytes = shotsByName.sumOf { it.size },
                bigVideos = bigVideos.first, bigVideoBytes = bigVideos.second,
                exactDupFiles = quickDupFiles, exactDupBytes = quickDupBytes
            )
        )

        val known = dao.items().filter { it.kind == "image" }.associateBy { it.id }
        val out = ArrayList<ScanItem>()
        var reused = 0
        var failed = 0
        var done = 0
        var lastGroupAt = 0
        val groupEvery = maxOf(400, metas.size / 4)

        for (m in metas) {
            val prev = known[m.id]
            // A row is reused only when everything the grouping needs is already in it. Rows from
            // before the structure grid existed (schema v3) are analysed once more.
            if (prev != null && prev.size == m.size && prev.modified == m.modified &&
                prev.hash != 0L && prev.struct != null
            ) {
                out.add(prev)
                reused++
                done++
                continue
            }
            val item = analyse(ctx, m.id, m.name, m.size, m.w, m.h, m.taken, m.modified, m.folder)
            if (item == null) {
                failed++
            } else {
                out.add(item)
                // Persist as we go: a scan killed by the system resumes from here next launch.
                if (out.size % BATCH == 0) dao.putItems(listOf(item))
            }
            done++
            if (done % 10 == 0) onProgress(done, metas.size)
            // Groups land while the scan runs, so a scan the system kills still leaves the user
            // groups to look at instead of an empty screen. The pass is cheap now: shapes and hashes
            // reject a pair before any histogram is touched.
            if (out.size >= 200 && done - lastGroupAt >= groupEvery) {
                lastGroupAt = done
                val partial = Matcher.groups(out.map { it.toCore() })
                dao.clearGroups()
                dao.putGroups(partial.map { g ->
                    GroupRow(
                        kind = g.kind.name, bestId = g.bestId, newestId = g.newestId,
                        memberIds = g.members.joinToString(",") { it.id.toString() },
                        bytes = g.members.sumOf { it.size }, scanId = startedAt
                    )
                })
                dao.putState(
                    ScanState(
                        startedAt = startedAt, finishedAt = 0L, scanned = out.size,
                        total = metas.size, totalBytes = out.sumOf { it.size }, done = false
                    )
                )
            }
        }
        onProgress(metas.size, metas.size)

        // Whole-file SHA-256 only where a byte-identical twin is possible (same size).
        val outSizes = out.groupingBy { it.size }.eachCount()
        for (i in out.indices) {
            val it = out[i]
            if (it.fileHash != null) continue
            val already = quickHash[it.id]
            if (already != null) {
                out[i] = it.copy(fileHash = already)
                continue
            }
            if ((outSizes[it.size] ?: 0) < 2) continue
            val h = sha256(ctx, Uri.parse(it.uri))
            if (h != null) out[i] = it.copy(fileHash = h)
        }
        val alive = out.map { it.id }.toHashSet()
        val gone = known.keys.filter { it !in alive }
        if (gone.isNotEmpty()) for (chunk in gone.chunked(500)) dao.deleteItems(chunk)
        for (chunk in out.chunked(BATCH)) dao.putItems(chunk)

        val scanId = startedAt
        val items = out.map { it.copy(scanId = scanId) }
        // Group over everything that is stored, so a video scan and an image scan do not wipe
        // each other's groups.
        val groups = Matcher.groups(dao.items().map { it.toCore() })
        dao.clearGroups()
        dao.putGroups(groups.map { g ->
            GroupRow(
                kind = g.kind.name,
                bestId = g.bestId,
                newestId = g.newestId,
                memberIds = g.members.joinToString(",") { it.id.toString() },
                bytes = g.members.sumOf { it.size },
                scanId = scanId
            )
        })
        dao.putState(
            ScanState(
                startedAt = scanId, finishedAt = System.currentTimeMillis(), scanned = items.size,
                total = metas.size, totalBytes = items.sumOf { it.size }, done = true
            )
        )
        dao.addLog(
            LogRow(
                at = System.currentTimeMillis(), action = "فحص الصور",
                detail = "اتفحص ${items.size} صورة، اتجاوزنا $reused من فحص سابق، $failed تعذّر قراءتها",
                bytes = items.sumOf { it.size }
            )
        )
        ScanStats(
            scanned = items.size, total = metas.size, bytes = items.sumOf { it.size },
            reused = reused, failed = failed,
            duplicates = groups.count { it.kind == GroupKind.DUPLICATE },
            versions = groups.count { it.kind == GroupKind.VERSION }
        )
    }

    private fun analyse(
        ctx: Context, id: Long, name: String, size: Long, w: Int, h: Int,
        taken: Long, modified: Long, folder: String
    ): ScanItem? {
        val uri = uriOf(id)
        var bmp: Bitmap? = null
        return try {
            bmp = ctx.contentResolver.loadThumbnail(uri, Size(THUMB, THUMB), null)
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val pixels = Pixels(bmp.width, bmp.height, px)
            val q = QualityScorer.of(pixels, if (w > 0) w else bmp.width, if (h > 0) h else bmp.height)
            var when_ = taken
            if (when_ <= 0L) when_ = exifDate(ctx, uri)
            val shot = Signals.looksLikeScreenshot(pixels)
            // A screenshot of a photo is only findable through the picture inside its chrome.
            val box = if (shot) Signals.boxSignals(pixels) else null
            ScanItem(
                id = id, kind = "image", uri = uri.toString(), name = name, folder = folder,
                size = size, w = if (w > 0) w else bmp.width, h = if (h > 0) h else bmp.height,
                takenAt = when_, modified = modified,
                hash = Signals.dHash(pixels), hist = Signals.histogram(pixels), lum = Signals.lumaHistogram(pixels),
                quality = q.total, qSharp = q.sharpness, qExposure = q.exposure,
                qResolution = q.resolution, qNoise = q.noise,
                fileHash = null, durationMs = 0, scanId = 0,
                struct = Signals.structure(pixels), shot = shot,
                boxHash = box?.first ?: 0L, boxHist = box?.second, boxLum = box?.third
            )
        } catch (e: Exception) {
            null
        } finally {
            bmp?.recycle()
        }
    }

    /** A file the phone itself calls a screenshot: named like one, or filed in a screenshot folder. */
    private fun looksNamedScreenshot(name: String, folder: String): Boolean {
        val n = name.lowercase()
        val f = folder.lowercase()
        return n.startsWith("screenshot") || n.startsWith("screen_") || n.contains("screenshot") ||
            f.contains("screenshot") || f.contains("screenshots") ||
            f.contains("لقطات") || f.contains("صور الشاشة")
    }

    /** Videos big enough to matter, from the media database alone. Needs the video permission. */
    private fun bigVideoCount(ctx: Context): Pair<Int, Long> = try {
        var n = 0
        var bytes = 0L
        ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Video.Media.SIZE), null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val size = c.getLong(0)
                if (size >= 100L * 1024L * 1024L) {
                    n++
                    bytes += size
                }
            }
        }
        n to bytes
    } catch (e: Exception) {
        0 to 0L
    }

    private fun exifDate(ctx: Context, uri: Uri): Long = try {
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val exif = ExifInterface(ins)
            val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
            if (raw == null) 0L else SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(raw)?.time ?: 0L
        } ?: 0L
    } catch (e: Exception) {
        0L
    }

    /** SHA-256 of the whole file, streamed. Null when the file cannot be read. */
    fun sha256(ctx: Context, uri: Uri): String? = try {
        ctx.contentResolver.openInputStream(uri)?.use { ins ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }
    } catch (e: Exception) {
        null
    }

    /** Signals for a picture the user picked as a reference. */
    fun signalsOfBitmap(bmp: Bitmap): Triple<Long, FloatArray, FloatArray> {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val p = Pixels(bmp.width, bmp.height, px)
        return Triple(Signals.dHash(p), Signals.histogram(p), Signals.lumaHistogram(p))
    }

    fun qualityOf(bmp: Bitmap): Quality {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return QualityScorer.of(Pixels(bmp.width, bmp.height, px), bmp.width, bmp.height)
    }
}

fun ScanItem.toCore(): Item = Item(
    id = id, w = w, h = h, hash = hash, hist = hist, lum = lum,
    takenAt = takenAt, modified = modified, quality = quality, size = size,
    fileHash = fileHash, q = Quality(qSharp, qExposure, qResolution, qNoise, 0.0, 0.0, 0.0, 0.0),
    durationMs = durationMs, frames = frames, struct = struct, shot = shot,
    boxHash = boxHash, boxHist = boxHist, boxLum = boxLum
)
