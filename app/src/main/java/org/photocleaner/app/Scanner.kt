package org.photocleaner.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.content.ContentUris
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Photo(
    val id: Long, val uri: Uri, val name: String, val size: Long,
    val w: Int, val h: Int,
    var sharp: Double = 0.0, var luma: Double = 0.0, var hash: Long = 0L,
    var dupOf: Long = -1L  // id of the better photo this one duplicates
)

object Scanner {
    suspend fun scan(ctx: Context, onProgress: (Int, Int) -> Unit): List<Photo> = withContext(Dispatchers.IO) {
        val out = ArrayList<Photo>()
        val proj = arrayOf(
            MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE, MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT
        )
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, proj, null, null,
            MediaStore.Images.Media.DATE_ADDED + " DESC"
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(
                    Photo(
                        id, ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id),
                        c.getString(1) ?: "", c.getLong(2), c.getInt(3), c.getInt(4)
                    )
                )
            }
        }
        val total = out.size
        for ((i, p) in out.withIndex()) {
            try {
                val bmp = ctx.contentResolver.loadThumbnail(p.uri, Size(96, 96), null)
                analyze(p, bmp)
                bmp.recycle()
            } catch (_: Exception) {
            }
            if (i % 10 == 0) onProgress(i, total)
        }
        onProgress(total, total)
        markDuplicates(out)
        out
    }

    private fun gray(b: Bitmap, w: Int, h: Int): DoubleArray {
        val s = Bitmap.createScaledBitmap(b, w, h, true)
        val px = IntArray(w * h)
        s.getPixels(px, 0, w, 0, 0, w, h)
        if (s !== b) s.recycle()
        return DoubleArray(w * h) { i ->
            0.299 * Color.red(px[i]) + 0.587 * Color.green(px[i]) + 0.114 * Color.blue(px[i])
        }
    }

    private fun analyze(p: Photo, bmp: Bitmap) {
        val n = 64
        val g = gray(bmp, n, n)
        p.luma = g.average()
        // Laplacian variance (sharpness)
        var sum = 0.0
        var sq = 0.0
        var cnt = 0
        for (y in 1 until n - 1) for (x in 1 until n - 1) {
            val l = 4 * g[y * n + x] - g[y * n + x - 1] - g[y * n + x + 1] - g[(y - 1) * n + x] - g[(y + 1) * n + x]
            sum += l; sq += l * l; cnt++
        }
        val mean = sum / cnt
        p.sharp = sq / cnt - mean * mean
        // dHash 9x8
        val d = gray(bmp, 9, 8)
        var hsh = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            hsh = hsh shl 1
            if (d[y * 9 + x] > d[y * 9 + x + 1]) hsh = hsh or 1L
        }
        p.hash = hsh
    }

    private fun markDuplicates(list: List<Photo>) {
        val valid = list.filter { it.hash != 0L }
            .sortedByDescending { it.w.toLong() * it.h + it.sharp.toLong() }
        val keepers = ArrayList<Photo>()
        for (p in valid) {
            val k = keepers.firstOrNull { java.lang.Long.bitCount(it.hash xor p.hash) <= 4 }
            if (k != null) p.dupOf = k.id else keepers.add(p)
        }
    }
}
