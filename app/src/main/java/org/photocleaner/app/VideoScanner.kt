package org.photocleaner.app

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.photocleaner.app.core.GroupKind
import org.photocleaner.app.core.Matcher
import org.photocleaner.app.core.Pixels
import org.photocleaner.app.core.Quality
import org.photocleaner.app.core.QualityScorer
import org.photocleaner.app.core.Signals

/**
 * Videos: exact copies are decided by the file's SHA-256 only. Everything else that looks alike is
 * a "version" of the same footage, and its newest edit is protected.
 *
 * Frame sampling costs real time, so it runs only for pairs whose length and dimensions already
 * agree, and never for videos that are byte-identical.
 */
object VideoScanner {

    private const val THUMB = 320
    private const val BATCH = 25

    private fun uriOf(id: Long): Uri =
        ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)

    suspend fun scanVideos(
        ctx: Context,
        dao: AppDao,
        onProgress: (done: Int, total: Int) -> Unit
    ): ScanStats {
        var finished = false
        try {
            val stats = scanOnce(ctx, dao, onProgress)
            finished = true
            return stats
        } finally {
            if (!finished) withContext(NonCancellable) { MediaScanner.settle(dao) }
        }
    }

    private suspend fun scanOnce(
        ctx: Context,
        dao: AppDao,
        onProgress: (done: Int, total: Int) -> Unit
    ): ScanStats = withContext(Dispatchers.IO) {
        val proj = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.DATE_TAKEN,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME
        )
        data class Meta(
            val id: Long, val name: String, val size: Long, val w: Int, val h: Int,
            val dur: Long, val taken: Long, val modified: Long, val folder: String
        )

        val metas = ArrayList<Meta>()
        ctx.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, proj, null, null,
            MediaStore.Video.Media.DATE_MODIFIED + " DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                metas.add(
                    Meta(
                        c.getLong(0), c.getString(1) ?: "", c.getLong(2), c.getInt(3), c.getInt(4),
                        c.getLong(5), c.getLong(6), c.getLong(7) * 1000L, c.getString(8) ?: ""
                    )
                )
            }
        }

        val startedAt = System.currentTimeMillis()
        dao.putState(
            ScanState(
                startedAt = startedAt, finishedAt = 0, scanned = 0,
                total = metas.size, totalBytes = 0, done = false
            )
        )
        val known = dao.items().filter { it.kind == "video" }.associateBy { it.id }
        val out = ArrayList<ScanItem>()
        var reused = 0
        var failed = 0
        var done = 0

        for (m in metas) {
            val prev = known[m.id]
            if (prev != null && prev.size == m.size && prev.modified == m.modified && prev.hash != 0L) {
                out.add(prev)
                reused++
                done++
                continue
            }
            val item = analyse(ctx, m.id, m.name, m.size, m.w, m.h, m.dur, m.taken, m.modified, m.folder)
            if (item == null) {
                failed++
            } else {
                out.add(item)
                if (out.size % BATCH == 0) dao.putItems(listOf(item))
            }
            done++
            if (done % 5 == 0) onProgress(done, metas.size)
            if (done % 200 == 0) dao.putState(
                ScanState(
                    startedAt = startedAt, finishedAt = 0, scanned = done,
                    total = metas.size, totalBytes = 0, done = false
                )
            )
        }
        onProgress(metas.size, metas.size)

        // Byte-identical copies: only files that share a size are worth hashing.
        val sizeCount = out.groupingBy { it.size }.eachCount()
        for (i in out.indices) {
            val it = out[i]
            if (it.fileHash != null || (sizeCount[it.size] ?: 0) < 2) continue
            val h = MediaScanner.sha256(ctx, Uri.parse(it.uri))
            if (h != null) out[i] = it.copy(fileHash = h)
        }

        // Sample three frames, but only where a version pair is actually possible.
        val core = out.map { it.toCore() }
        val needFrames = HashSet<Int>()
        for (i in core.indices) for (j in i + 1 until core.size) {
            if (core[i].fileHash != null && core[i].fileHash == core[j].fileHash) continue
            if (Matcher.videoCandidates(core[i], core[j])) {
                needFrames.add(i)
                needFrames.add(j)
            }
        }
        var sampled = 0
        for (i in needFrames) {
            val it = out[i]
            if (it.frames != null) continue
            val f = framesOf(ctx, Uri.parse(it.uri), it.durationMs)
            if (f != null) {
                out[i] = it.copy(frames = f)
                sampled++
            }
        }

        val alive = out.map { it.id }.toHashSet()
        val gone = known.keys.filter { it !in alive }
        if (gone.isNotEmpty()) for (chunk in gone.chunked(500)) dao.deleteItems(chunk)
        for (chunk in out.chunked(BATCH)) dao.putItems(chunk)

        val scanId = System.currentTimeMillis()
        val items = out.map { it.copy(scanId = scanId) }
        val groups = MediaScanner.settle(dao)
        dao.putState(
            ScanState(
                startedAt = startedAt, finishedAt = System.currentTimeMillis(), scanned = items.size,
                total = metas.size, totalBytes = items.sumOf { it.size }, done = true
            )
        )
        dao.addLog(
            LogRow(
                at = System.currentTimeMillis(), action = "فحص الفيديو",
                detail = "اتفحص ${items.size} فيديو، $sampled عيّنة فريمات، $failed تعذّر قراءتها",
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
        dur: Long, taken: Long, modified: Long, folder: String
    ): ScanItem? {
        val uri = uriOf(id)
        var bmp: Bitmap? = null
        return try {
            bmp = ctx.contentResolver.loadThumbnail(uri, Size(THUMB, THUMB), null)
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val pixels = Pixels(bmp.width, bmp.height, px)
            val q = QualityScorer.of(pixels, if (w > 0) w else bmp.width, if (h > 0) h else bmp.height)
            ScanItem(
                id = id, kind = "video", uri = uri.toString(), name = name, folder = folder,
                size = size, w = if (w > 0) w else bmp.width, h = if (h > 0) h else bmp.height,
                takenAt = taken, modified = modified,
                hash = Signals.dHash(pixels), hist = Signals.histogram(pixels), lum = Signals.lumaHistogram(pixels),
                quality = q.total, qSharp = q.sharpness, qExposure = q.exposure,
                qResolution = q.resolution, qNoise = q.noise,
                fileHash = null, durationMs = dur, scanId = 0, frames = null
            )
        } catch (e: Exception) {
            null
        } finally {
            bmp?.recycle()
        }
    }

    /** dHash of the frame at 10%, 50% and 90% of the clip. */
    private fun framesOf(ctx: Context, uri: Uri, durationMs: Long): LongArray? {
        if (durationMs <= 0) return null
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            val out = LongArray(3)
            var i = 0
            for (frac in doubleArrayOf(0.1, 0.5, 0.9)) {
                val us = (durationMs * 1000.0 * frac).toLong()
                val bmp = r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
                val px = IntArray(bmp.width * bmp.height)
                bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                out[i++] = Signals.dHash(Pixels(bmp.width, bmp.height, px))
                bmp.recycle()
            }
            out
        } catch (e: Exception) {
            null
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
    }
}
