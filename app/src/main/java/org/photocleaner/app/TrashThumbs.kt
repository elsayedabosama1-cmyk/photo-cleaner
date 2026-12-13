package org.photocleaner.app

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import java.io.File
import java.io.FileOutputStream

/**
 * A small copy of each picture, saved in the app's own cache before the file leaves for the trash.
 *
 * A trashed media row is not readable again on every device, so the trash screen draws from this
 * copy instead. Nothing here leaves the phone and it lives in the cache directory.
 */
object TrashThumbs {

    private fun dir(ctx: Context): File = File(ctx.cacheDir, "trash_thumbs").apply { mkdirs() }

    fun file(ctx: Context, itemId: Long): File = File(dir(ctx), "t_$itemId.jpg")

    /** Best effort on purpose: a missing thumbnail must never block a delete. */
    fun save(ctx: Context, itemId: Long, uri: String): Boolean = try {
        val bmp: Bitmap? = ctx.contentResolver.loadThumbnail(Uri.parse(uri), Size(320, 320), null)
        if (bmp == null) false else {
            val out = FileOutputStream(file(ctx, itemId))
            bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
            out.close()
            bmp.recycle()
            true
        }
    } catch (e: Exception) {
        false
    }
}
