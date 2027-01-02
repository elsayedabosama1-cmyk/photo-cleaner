package org.photocleaner.app

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class Prepared(
    val ok: List<ScanItem>,
    val skipped: List<String>,   // human readable reasons, one per file
)

/**
 * Moving media to the system trash, and getting it back.
 *
 * Nothing leaves this file without a recorded SHA-256, so a restore can be verified:
 * the file that comes back must hash to the same value it had before it left.
 */
object TrashManager {

    /** True when the platform column can be read, i.e. the provider knows about trashed media. */
    fun trashSupported(ctx: Context): Boolean = try {
        ctx.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Images.Media._ID, MediaStore.MediaColumns.IS_TRASHED),
            null, null, null, null
        )?.use { it.moveToFirst() }
        true
    } catch (e: Exception) {
        false
    }

    /**
     * Re-checks each file against the scan, then hashes it.
     * A file whose metadata changed since the scan is skipped: it must be re-scanned, not deleted.
     */
    suspend fun prepare(ctx: Context, items: List<ScanItem>): Prepared = withContext(Dispatchers.IO) {
        val ok = ArrayList<ScanItem>()
        val skipped = ArrayList<String>()
        for (it in items) {
            val uri = Uri.parse(it.uri)
            val meta = currentMeta(ctx, uri)
            if (meta == null) {
                skipped.add("${it.name}: مش موجود أو مش مقروء")
                continue
            }
            if (meta.first != it.size || meta.second != it.modified) {
                skipped.add("${it.name}: اتغيّر بعد الفحص — محتاج فحص جديد")
                continue
            }
            val h = it.fileHash ?: MediaScanner.sha256(ctx, uri)
            if (h == null) {
                skipped.add("${it.name}: تعذّر التحقق من بياناته")
                continue
            }
            ok.add(it.copy(fileHash = h))
        }
        Prepared(ok, skipped)
    }

    private fun currentMeta(ctx: Context, uri: Uri): Pair<Long, Long>? = try {
        ctx.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED),
            null, null, null
        )?.use { c ->
            if (c.moveToFirst()) c.getLong(0) to c.getLong(1) * 1000L else null
        }
    } catch (e: Exception) {
        null
    }

    fun trashRequest(ctx: Context, uris: List<Uri>): IntentSender =
        MediaStore.createTrashRequest(ctx.contentResolver, uris, true).intentSender

    /**
     * حذف نهائي: النظام بيعرض تأكيده، وبعدها بيشيل الملفات من الجهاز والمساحة بتتحرر فورًا.
     * ده الطريق اللي بيحرر مساحة فعلًا، ومالوش رجوع.
     */
    fun deleteRequest(ctx: Context, uris: List<Uri>): IntentSender =
        MediaStore.createDeleteRequest(ctx.contentResolver, uris).intentSender

    fun untrashRequest(ctx: Context, uris: List<Uri>): IntentSender =
        MediaStore.createTrashRequest(ctx.contentResolver, uris, false).intentSender

    /**
     * Which of these items the provider now reports as trashed.
     * Each item is read through its own uri: a video id does not live in the images collection, so
     * rebuilding the uri from the id silently reported every video as "not trashed".
     */
    fun trashedNow(ctx: Context, items: List<ScanItem>): Set<Long> {
        val out = HashSet<Long>()
        for (it in items) {
            try {
                ctx.contentResolver.query(
                    Uri.parse(it.uri), arrayOf(MediaStore.MediaColumns.IS_TRASHED), null, null, null
                )?.use { c -> if (c.moveToFirst() && c.getInt(0) == 1) out.add(it.id) }
            } catch (e: Exception) {
            }
        }
        return out
    }

    /**
     * Which of these items are really gone from the provider, i.e. a permanent delete happened.
     * A read that fails is not counted: the counter must never claim space that is still taken.
     */
    fun goneNow(ctx: Context, items: List<ScanItem>): Set<Long> {
        val out = HashSet<Long>()
        for (it in items) {
            val exists = try {
                ctx.contentResolver.query(
                    Uri.parse(it.uri), arrayOf(MediaStore.MediaColumns._ID), null, null, null
                )?.use { c -> c.moveToFirst() } ?: false
            } catch (e: Exception) {
                true
            }
            if (!exists) out.add(it.id)
        }
        return out
    }

    /** Restored files must hash back to the value recorded before they left. */
    suspend fun verifyRestored(ctx: Context, rows: List<TrashRow>): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            var good = 0
            var bad = 0
            for (r in rows) {
                val h = MediaScanner.sha256(ctx, Uri.parse(r.uri))
                if (h != null && h == r.fileHash) good++ else bad++
            }
            good to bad
        }
}
