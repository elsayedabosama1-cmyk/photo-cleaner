package org.photocleaner.app.core

import kotlin.math.abs

enum class GroupKind { DUPLICATE, VERSION }

/**
 * One media item as far as grouping is concerned.
 * [hash] is the 64-bit perceptual hash (dHash for photos, middle frame for video, first page for PDF).
 * [fileHash] is the SHA-256 of the whole file, when it has been computed.
 */
data class Item(
    val id: Long,
    val w: Int,
    val h: Int,
    val hash: Long,
    val hist: FloatArray?,
    val lum: FloatArray? = null,
    val takenAt: Long,
    val modified: Long,
    val quality: Double,
    val size: Long,
    val fileHash: String? = null,
    val q: Quality? = null,
    val durationMs: Long = 0,
    val frames: LongArray? = null,
    /** 24x24 normalised luma grid: the fine structure the 64-bit hash cannot hold. */
    val struct: FloatArray? = null,
    /** A screenshot or a photographed document: flat background, so layout alone proves nothing. */
    val shot: Boolean = false
) {
    override fun equals(other: Any?) = other is Item && other.id == id
    override fun hashCode() = id.hashCode()
}

data class Group(
    val kind: GroupKind,
    val members: List<Item>, // newest first
    val bestId: Long,
    val newestId: Long
) {
    /**
     * The copy the app always keeps.
     *
     * Byte-identical copies are the same picture, so "best quality" says nothing about them and the
     * newest is the keeper. For versions the highest quality wins.
     */
    val keeperId: Long get() = if (kind == GroupKind.DUPLICATE) newestId else bestId

    /**
     * What a delete may not touch: the keeper, plus the newest edit when the group has a third file
     * to give. A two-file group always leaves one file the user can delete — otherwise a pair whose
     * best quality and newest edit are different files could never be cleaned at all.
     */
    val protectedIds: Set<Long>
        get() {
            val out = HashSet<Long>()
            out.add(keeperId)
            if (kind == GroupKind.VERSION && newestId != keeperId && members.size >= 3) out.add(newestId)
            return out
        }

    val deletable: List<Item> get() = members.filter { it.id !in protectedIds }
}

/**
 * Grouping rules, tuned to be conservative: two different pictures must never land in one group.
 *
 * - DUPLICATE: identical SHA-256 of the file. Nothing else is called a duplicate.
 * - VERSION: similar signals (dHash + colour histogram + a 24x24 structure grid + aspect ratio,
 *   or a burst gap in capture time) but a different file. Shown separately, newest edit protected.
 *   A screenshot must match on structure almost exactly, because its layout is shared with every
 *   other screenshot of the same app.
 */
object Matcher {

    const val VERSION_MAX_HASH = 5
    const val VERSION_MAX_CHROMA = 0.08
    const val VERSION_MAX_LUMA = 0.45
    const val VERSION_MAX_DARK = 0.25
    const val VERSION_MAX_ASPECT = 0.03
    // An exposure change moves the colour mix but not the structure. Bounds for that case only,
    // and only when the hash and the colour layout say it is the same picture.
    const val EXPOSURE_MAX_HASH = 3
    const val EXPOSURE_MAX_LAYOUT = 0.06
    const val EXPOSURE_MAX_CHROMA = 0.30
    const val EXPOSURE_MAX_LUMA = 0.60
    const val EXPOSURE_MAX_DARK = 0.30
    const val BURST_GAP_MS = 2500L
    const val BURST_MAX_HASH = 12
    const val BURST_MAX_CHROMA = 0.10
    const val BURST_MAX_LUMA = 0.55
    const val BURST_MAX_DARK = 0.30
    const val BURST_MAX_ASPECT = 0.015
    const val BURST_MAX_DIM_DIFF = 0.10
    const val VIDEO_MAX_FRAME_HASH = 8
    const val VIDEO_MAX_DURATION_DIFF = 0.03
    /**
     * Screenshots. Measured: two different phone screens with the same layout keep the hash at
     * distance 0-5, the colour layout at 0.00-0.02 and the luma histogram at 0.00 - the old rules
     * called every pair a version. A re-saved copy of one screen stays at hash 0-2 and structure
     * 0.00-0.01, so the gate sits between the two.
     *
     * The same measurement says why this gate is only used for screenshots: on a camera picture a
     * 5% crop already moves the structure by 0.24, so applying it to ordinary photos would start
     * dropping real versions.
     */
    const val SHOT_MAX_HASH = 2
    const val SHOT_MAX_STRUCT = 0.05

    fun isVersion(a: Item, b: Item): Boolean {
        if (a.id == b.id) return false
        if (a.hash == 0L || b.hash == 0L) return false
        if (a.durationMs > 0 || b.durationMs > 0) return isVideoVersion(a, b)
        val aspect = Signals.aspectDiff(a.w, a.h, b.w, b.h)
        if (aspect > VERSION_MAX_ASPECT) return false
        val hd = Signals.hamming(a.hash, b.hash)
        val chromaD = if (a.hist != null && b.hist != null) Signals.chromaDistance(a.hist, b.hist) else 1.0
        val darkD = if (a.hist != null && b.hist != null) Signals.darkShareDiff(a.hist, b.hist) else 1.0
        val lumaD = if (a.lum != null && b.lum != null) Signals.histDistance(a.lum, b.lum) else 1.0
        val structD = Signals.structDistance(a.struct, b.struct)
        // A screenshot's layout is the same in every screenshot of that app, so hash and colour
        // agreement prove nothing: the picture itself has to agree almost exactly.
        if (a.shot || b.shot) {
            return hd <= SHOT_MAX_HASH && structD != null && structD <= SHOT_MAX_STRUCT &&
                chromaD <= VERSION_MAX_CHROMA && darkD <= VERSION_MAX_DARK && lumaD <= VERSION_MAX_LUMA
        }
        if (hd <= VERSION_MAX_HASH && chromaD <= VERSION_MAX_CHROMA &&
            darkD <= VERSION_MAX_DARK && lumaD <= VERSION_MAX_LUMA) return true
        val layoutD = if (a.hist != null && b.hist != null) Signals.layoutDistance(a.hist, b.hist) else null
        if (hd <= EXPOSURE_MAX_HASH && layoutD != null && layoutD <= EXPOSURE_MAX_LAYOUT &&
            chromaD <= EXPOSURE_MAX_CHROMA && lumaD <= EXPOSURE_MAX_LUMA &&
            darkD <= EXPOSURE_MAX_DARK) return true
        if (a.takenAt > 0 && b.takenAt > 0 && abs(a.takenAt - b.takenAt) <= BURST_GAP_MS &&
            aspect <= BURST_MAX_ASPECT && hd <= BURST_MAX_HASH &&
            chromaD <= BURST_MAX_CHROMA && lumaD <= BURST_MAX_LUMA && darkD <= BURST_MAX_DARK &&
            dimDiff(a.w, b.w) <= BURST_MAX_DIM_DIFF && dimDiff(a.h, b.h) <= BURST_MAX_DIM_DIFF
        ) return true
        return false
    }

    /** Two encodes of the same footage: same length, same frame, different file. */
    fun isVideoVersion(a: Item, b: Item): Boolean {
        if (a.durationMs <= 0 || b.durationMs <= 0) return false
        val dd = abs(a.durationMs - b.durationMs).toDouble() / maxOf(a.durationMs, b.durationMs)
        if (dd > VIDEO_MAX_DURATION_DIFF) return false
        if (dimDiff(a.w, b.w) > BURST_MAX_DIM_DIFF || dimDiff(a.h, b.h) > BURST_MAX_DIM_DIFF) return false
        val fa = a.frames
        val fb = b.frames
        if (fa != null && fb != null && fa.size >= 3 && fb.size >= 3) {
            var hits = 0
            for (i in 0 until 3) if (Signals.hamming(fa[i], fb[i]) <= VIDEO_MAX_FRAME_HASH) hits++
            return hits >= 2
        }
        return Signals.hamming(a.hash, b.hash) <= VIDEO_MAX_FRAME_HASH
    }

    /** Cheap pre-check used to decide whether sampling three frames is worth the cost. */
    fun videoCandidates(a: Item, b: Item): Boolean {
        if (a.durationMs <= 0 || b.durationMs <= 0) return false
        val dd = abs(a.durationMs - b.durationMs).toDouble() / maxOf(a.durationMs, b.durationMs)
        if (dd > VIDEO_MAX_DURATION_DIFF) return false
        return dimDiff(a.w, b.w) <= BURST_MAX_DIM_DIFF && dimDiff(a.h, b.h) <= BURST_MAX_DIM_DIFF
    }

    private fun dimDiff(a: Int, b: Int): Double {
        if (a <= 0 || b <= 0) return 1.0
        return abs(a - b).toDouble() / maxOf(a, b)
    }

    /** Identical files (same SHA-256), newest first. */
    fun exactDuplicates(items: List<Item>): List<Group> =
        items.filter { it.fileHash != null }
            .groupBy { it.fileHash!! }
            .filter { it.value.size > 1 }
            .values
            .map { make(GroupKind.DUPLICATE, it) }
            .sortedByDescending { it.members.first().size }

    /**
     * Similar-but-different items. Items that already share an exact file hash are left out:
     * those are duplicates, not versions.
     */
    fun versions(items: List<Item>): List<Group> {
        val candidates = items.filter { it.hash != 0L }
            .groupBy { it.fileHash ?: "id:${it.id}" }
            .filter { it.value.size == 1 }
            .values
            .map { it.first() }
        val n = candidates.size
        if (n < 2) return emptyList()
        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var c = x
            while (parent[c] != c) {
                val next = parent[c]
                parent[c] = r
                c = next
            }
            return r
        }
        for (i in 0 until n) {
            val a = candidates[i]
            for (j in i + 1 until n) {
                val b = candidates[j]
                if (find(i) == find(j)) continue
                if (isVersion(a, b)) parent[find(i)] = find(j)
            }
        }
        return (0 until n).groupBy { find(it) }
            .values
            .filter { it.size > 1 }
            .map { idx -> make(GroupKind.VERSION, idx.map { candidates[it] }) }
            .sortedByDescending { it.members.size }
    }

    fun groups(items: List<Item>): List<Group> = exactDuplicates(items) + versions(items)

    /**
     * Looking for the library's matches to a picture the user picked. Wider than the automatic
     * grouping on purpose: a byte-identical file always counts, and near-identical signals count
     * even when the framing changed a little. Each hit carries a score so the user can judge.
     */
    /**
     * Thresholds measured on real photos: four shots of the same fabric with different crops and
     * zoom scored 65-75 here, while two unrelated screenshots scored 30-34 and were rejected.
     * Colour carries the decision (a hash cannot survive a zoom); structure only fine-tunes the score.
     */
    /**
     * Measured on pairs of pictures: one picture after a resize, a small exposure change, a blur, a
     * shift or a crop stays at hash distance <= 13 and colour-layout distance <= 0.05, while two
     * different pictures sit at hash distance >= 23 and layout distance >= 0.12. These gates sit in
     * that gap, so a match is the same picture, not merely a similar-looking one.
     */
    const val REF_MAX_HASH = 16
    const val REF_MAX_LAYOUT = 0.09
    const val REF_MAX_CHROMA = 0.30
    const val REF_MAX_LUMA = 0.55
    /** Width and height may differ by at most this share, unless the shots are moments apart. */
    const val REF_MAX_DIM_DIFF = 0.25
    /** Two frames from the same ten seconds of the same subject: a burst, not a different picture. */
    const val REF_TIME_WINDOW_MS = 10_000L
    /** Nothing below this is offered as a match: the score is match strength, not a ranking. */
    const val REF_MIN_SCORE = 60

    data class RefHit(
        val item: Item,
        val score: Int,
        val exact: Boolean,
        val hashDistance: Int,
        val dimDiff: Double = 0.0,
        val sameMoment: Boolean = false
    )

    fun referenceMatches(
        ref: Item,
        refWindows: LongArray?,
        candidates: List<Item>,
        limit: Int = 80
    ): List<RefHit> {
        val out = ArrayList<RefHit>()
        for (c in candidates) {
            if (c.hash == 0L && c.fileHash == null) continue
            val exact = ref.fileHash != null && c.fileHash != null && ref.fileHash == c.fileHash
            val hd = if (refWindows != null && refWindows.isNotEmpty())
                refWindows.minOf { Signals.hamming(it, c.hash) }
            else Signals.hamming(ref.hash, c.hash)
            val chroma = if (ref.hist != null && c.hist != null) Signals.chromaDistance(ref.hist, c.hist) else 1.0
            val luma = if (ref.lum != null && c.lum != null) Signals.histDistance(ref.lum, c.lum) else 1.0
            val layout = if (ref.hist != null && c.hist != null) Signals.layoutDistance(ref.hist, c.hist) else null
            val dd = maxOf(dimDiff(ref.w, c.w), dimDiff(ref.h, c.h))
            val sameMoment = ref.takenAt > 0 && c.takenAt > 0 &&
                abs(ref.takenAt - c.takenAt) <= REF_TIME_WINDOW_MS
            // A resize keeps colour, layout and structure intact and changes only the pixel count.
            val resized = hd <= 6 && (layout ?: 0.0) <= 0.02
            val shapeOk = dd <= REF_MAX_DIM_DIFF || sameMoment || resized
            val near = hd <= REF_MAX_HASH && (layout == null || layout <= REF_MAX_LAYOUT) &&
                chroma <= REF_MAX_CHROMA && luma <= REF_MAX_LUMA && shapeOk
            if (!exact && !near) continue
            val score = if (exact) 100 else {
                val hPart = 1.0 - minOf(hd, 32).toDouble() / 32.0
                val yPart = 1.0 - ((layout ?: 0.0) / REF_MAX_LAYOUT).coerceIn(0.0, 1.0)
                val cPart = 1.0 - (chroma / REF_MAX_CHROMA).coerceIn(0.0, 1.0)
                val lPart = 1.0 - (luma / REF_MAX_LUMA).coerceIn(0.0, 1.0)
                val dPart = (1.0 - dd).coerceIn(0.0, 1.0)
                val bonus = if (sameMoment) 0.08 else 0.0
                val raw = (0.25 * hPart + 0.30 * yPart + 0.20 * cPart +
                    0.10 * lPart + 0.15 * dPart + bonus).coerceIn(0.0, 1.0)
                (raw * 100.0).toInt().coerceIn(0, 99)
            }
            if (score < REF_MIN_SCORE) continue
            out.add(RefHit(c, score, exact, hd, dd, sameMoment))
        }
        return out.sortedWith(compareByDescending<RefHit> { it.exact }.thenByDescending { it.score }).take(limit)
    }

    private fun make(kind: GroupKind, members: List<Item>): Group {
        val sorted = members.sortedByDescending { it.modified }
        val best = members.maxByOrNull { it.quality }!!
        val newest = sorted.first()
        return Group(kind, sorted, best.id, newest.id)
    }
}
package org.photocleaner.app.core

import kotlin.math.abs

enum class GroupKind { DUPLICATE, VERSION }

/**
 * One media item as far as grouping is concerned.
 * [hash] is the 64-bit perceptual hash (dHash for photos, middle frame for video, first page for PDF).
 * [fileHash] is the SHA-256 of the whole file, when it has been computed.
 */
data class Item(
    val id: Long,
    val w: Int,
    val h: Int,
    val hash: Long,
    val hist: FloatArray?,
    val lum: FloatArray? = null,
    val takenAt: Long,
    val modified: Long,
    val quality: Double,
    val size: Long,
    val fileHash: String? = null,
    val q: Quality? = null,
    val durationMs: Long = 0,
    val frames: LongArray? = null,
    /** 24x24 normalised luma grid: the fine structure the 64-bit hash cannot hold. */
    val struct: FloatArray? = null,
    /** A screenshot or a photographed document: flat background, so layout alone proves nothing. */
    val shot: Boolean = false
) {
    override fun equals(other: Any?) = other is Item && other.id == id
    override fun hashCode() = id.hashCode()
}

data class Group(
    val kind: GroupKind,
    val members: List<Item>, // newest first
    val bestId: Long,
    val newestId: Long
) {
    val protectedIds: Set<Long> get() = setOf(bestId, newestId)
    val deletable: List<Item> get() = members.filter { it.id !in protectedIds }
}

/**
 * Grouping rules, tuned to be conservative: two different pictures must never land in one group.
 *
 * - DUPLICATE: identical SHA-256 of the file. Nothing else is called a duplicate.
 * - VERSION: similar signals (dHash + colour histogram + a 24x24 structure grid + aspect ratio,
 *   or a burst gap in capture time) but a different file. Shown separately, newest edit protected.
 *   A screenshot must match on structure almost exactly, because its layout is shared with every
 *   other screenshot of the same app.
 */
object Matcher {

    const val VERSION_MAX_HASH = 5
    const val VERSION_MAX_CHROMA = 0.08
    const val VERSION_MAX_LUMA = 0.45
    const val VERSION_MAX_DARK = 0.25
    const val VERSION_MAX_ASPECT = 0.03
    // An exposure change moves the colour mix but not the structure. Bounds for that case only,
    // and only when the hash and the colour layout say it is the same picture.
    const val EXPOSURE_MAX_HASH = 3
    const val EXPOSURE_MAX_LAYOUT = 0.06
    const val EXPOSURE_MAX_CHROMA = 0.30
    const val EXPOSURE_MAX_LUMA = 0.60
    const val EXPOSURE_MAX_DARK = 0.30
    const val BURST_GAP_MS = 2500L
    const val BURST_MAX_HASH = 12
    const val BURST_MAX_CHROMA = 0.10
    const val BURST_MAX_LUMA = 0.55
    const val BURST_MAX_DARK = 0.30
    const val BURST_MAX_ASPECT = 0.015
    const val BURST_MAX_DIM_DIFF = 0.10
    const val VIDEO_MAX_FRAME_HASH = 8
    const val VIDEO_MAX_DURATION_DIFF = 0.03
    /**
     * Screenshots. Measured: two different phone screens with the same layout keep the hash at
     * distance 0-5, the colour layout at 0.00-0.02 and the luma histogram at 0.00 - the old rules
     * called every pair a version. A re-saved copy of one screen stays at hash 0-2 and structure
     * 0.00-0.01, so the gate sits between the two.
     *
     * The same measurement says why this gate is only used for screenshots: on a camera picture a
     * 5% crop already moves the structure by 0.24, so applying it to ordinary photos would start
     * dropping real versions.
     */
    const val SHOT_MAX_HASH = 2
    const val SHOT_MAX_STRUCT = 0.05

    fun isVersion(a: Item, b: Item): Boolean {
        if (a.id == b.id) return false
        if (a.hash == 0L || b.hash == 0L) return false
        if (a.durationMs > 0 || b.durationMs > 0) return isVideoVersion(a, b)
        val aspect = Signals.aspectDiff(a.w, a.h, b.w, b.h)
        if (aspect > VERSION_MAX_ASPECT) return false
        val hd = Signals.hamming(a.hash, b.hash)
        val chromaD = if (a.hist != null && b.hist != null) Signals.chromaDistance(a.hist, b.hist) else 1.0
        val darkD = if (a.hist != null && b.hist != null) Signals.darkShareDiff(a.hist, b.hist) else 1.0
        val lumaD = if (a.lum != null && b.lum != null) Signals.histDistance(a.lum, b.lum) else 1.0
        val structD = Signals.structDistance(a.struct, b.struct)
        // A screenshot's layout is the same in every screenshot of that app, so hash and colour
        // agreement prove nothing: the picture itself has to agree almost exactly.
        if (a.shot || b.shot) {
            return hd <= SHOT_MAX_HASH && structD != null && structD <= SHOT_MAX_STRUCT &&
                chromaD <= VERSION_MAX_CHROMA && darkD <= VERSION_MAX_DARK && lumaD <= VERSION_MAX_LUMA
        }
        if (hd <= VERSION_MAX_HASH && chromaD <= VERSION_MAX_CHROMA &&
            darkD <= VERSION_MAX_DARK && lumaD <= VERSION_MAX_LUMA) return true
        val layoutD = if (a.hist != null && b.hist != null) Signals.layoutDistance(a.hist, b.hist) else null
        if (hd <= EXPOSURE_MAX_HASH && layoutD != null && layoutD <= EXPOSURE_MAX_LAYOUT &&
            chromaD <= EXPOSURE_MAX_CHROMA && lumaD <= EXPOSURE_MAX_LUMA &&
            darkD <= EXPOSURE_MAX_DARK) return true
        if (a.takenAt > 0 && b.takenAt > 0 && abs(a.takenAt - b.takenAt) <= BURST_GAP_MS &&
            aspect <= BURST_MAX_ASPECT && hd <= BURST_MAX_HASH &&
            chromaD <= BURST_MAX_CHROMA && lumaD <= BURST_MAX_LUMA && darkD <= BURST_MAX_DARK &&
            dimDiff(a.w, b.w) <= BURST_MAX_DIM_DIFF && dimDiff(a.h, b.h) <= BURST_MAX_DIM_DIFF
        ) return true
        return false
    }

    /** Two encodes of the same footage: same length, same frame, different file. */
    fun isVideoVersion(a: Item, b: Item): Boolean {
        if (a.durationMs <= 0 || b.durationMs <= 0) return false
        val dd = abs(a.durationMs - b.durationMs).toDouble() / maxOf(a.durationMs, b.durationMs)
        if (dd > VIDEO_MAX_DURATION_DIFF) return false
        if (dimDiff(a.w, b.w) > BURST_MAX_DIM_DIFF || dimDiff(a.h, b.h) > BURST_MAX_DIM_DIFF) return false
        val fa = a.frames
        val fb = b.frames
        if (fa != null && fb != null && fa.size >= 3 && fb.size >= 3) {
            var hits = 0
            for (i in 0 until 3) if (Signals.hamming(fa[i], fb[i]) <= VIDEO_MAX_FRAME_HASH) hits++
            return hits >= 2
        }
        return Signals.hamming(a.hash, b.hash) <= VIDEO_MAX_FRAME_HASH
    }

    /** Cheap pre-check used to decide whether sampling three frames is worth the cost. */
    fun videoCandidates(a: Item, b: Item): Boolean {
        if (a.durationMs <= 0 || b.durationMs <= 0) return false
        val dd = abs(a.durationMs - b.durationMs).toDouble() / maxOf(a.durationMs, b.durationMs)
        if (dd > VIDEO_MAX_DURATION_DIFF) return false
        return dimDiff(a.w, b.w) <= BURST_MAX_DIM_DIFF && dimDiff(a.h, b.h) <= BURST_MAX_DIM_DIFF
    }

    private fun dimDiff(a: Int, b: Int): Double {
        if (a <= 0 || b <= 0) return 1.0
        return abs(a - b).toDouble() / maxOf(a, b)
    }

    /** Identical files (same SHA-256), newest first. */
    fun exactDuplicates(items: List<Item>): List<Group> =
        items.filter { it.fileHash != null }
            .groupBy { it.fileHash!! }
            .filter { it.value.size > 1 }
            .values
            .map { make(GroupKind.DUPLICATE, it) }
            .sortedByDescending { it.members.first().size }

    /**
     * Similar-but-different items. Items that already share an exact file hash are left out:
     * those are duplicates, not versions.
     */
    fun versions(items: List<Item>): List<Group> {
        val candidates = items.filter { it.hash != 0L }
            .groupBy { it.fileHash ?: "id:${it.id}" }
            .filter { it.value.size == 1 }
            .values
            .map { it.first() }
        val n = candidates.size
        if (n < 2) return emptyList()
        val parent = IntArray(n) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var c = x
            while (parent[c] != c) {
                val next = parent[c]
                parent[c] = r
                c = next
            }
            return r
        }
        for (i in 0 until n) {
            val a = candidates[i]
            for (j in i + 1 until n) {
                val b = candidates[j]
                if (find(i) == find(j)) continue
                if (isVersion(a, b)) parent[find(i)] = find(j)
            }
        }
        return (0 until n).groupBy { find(it) }
            .values
            .filter { it.size > 1 }
            .map { idx -> make(GroupKind.VERSION, idx.map { candidates[it] }) }
            .sortedByDescending { it.members.size }
    }

    fun groups(items: List<Item>): List<Group> = exactDuplicates(items) + versions(items)

    /**
     * Looking for the library's matches to a picture the user picked. Wider than the automatic
     * grouping on purpose: a byte-identical file always counts, and near-identical signals count
     * even when the framing changed a little. Each hit carries a score so the user can judge.
     */
    /**
     * Thresholds measured on real photos: four shots of the same fabric with different crops and
     * zoom scored 65-75 here, while two unrelated screenshots scored 30-34 and were rejected.
     * Colour carries the decision (a hash cannot survive a zoom); structure only fine-tunes the score.
     */
    /**
     * Measured on pairs of pictures: one picture after a resize, a small exposure change, a blur, a
     * shift or a crop stays at hash distance <= 13 and colour-layout distance <= 0.05, while two
     * different pictures sit at hash distance >= 23 and layout distance >= 0.12. These gates sit in
     * that gap, so a match is the same picture, not merely a similar-looking one.
     */
    const val REF_MAX_HASH = 16
    const val REF_MAX_LAYOUT = 0.09
    const val REF_MAX_CHROMA = 0.30
    const val REF_MAX_LUMA = 0.55
    /** Width and height may differ by at most this share, unless the shots are moments apart. */
    const val REF_MAX_DIM_DIFF = 0.25
    /** Two frames from the same ten seconds of the same subject: a burst, not a different picture. */
    const val REF_TIME_WINDOW_MS = 10_000L
    /** Nothing below this is offered as a match: the score is match strength, not a ranking. */
    const val REF_MIN_SCORE = 60

    data class RefHit(
        val item: Item,
        val score: Int,
        val exact: Boolean,
        val hashDistance: Int,
        val dimDiff: Double = 0.0,
        val sameMoment: Boolean = false
    )

    fun referenceMatches(
        ref: Item,
        refWindows: LongArray?,
        candidates: List<Item>,
        limit: Int = 80
    ): List<RefHit> {
        val out = ArrayList<RefHit>()
        for (c in candidates) {
            if (c.hash == 0L && c.fileHash == null) continue
            val exact = ref.fileHash != null && c.fileHash != null && ref.fileHash == c.fileHash
            val hd = if (refWindows != null && refWindows.isNotEmpty())
                refWindows.minOf { Signals.hamming(it, c.hash) }
            else Signals.hamming(ref.hash, c.hash)
            val chroma = if (ref.hist != null && c.hist != null) Signals.chromaDistance(ref.hist, c.hist) else 1.0
            val luma = if (ref.lum != null && c.lum != null) Signals.histDistance(ref.lum, c.lum) else 1.0
            val layout = if (ref.hist != null && c.hist != null) Signals.layoutDistance(ref.hist, c.hist) else null
            val dd = maxOf(dimDiff(ref.w, c.w), dimDiff(ref.h, c.h))
            val sameMoment = ref.takenAt > 0 && c.takenAt > 0 &&
                abs(ref.takenAt - c.takenAt) <= REF_TIME_WINDOW_MS
            // A resize keeps colour, layout and structure intact and changes only the pixel count.
            val resized = hd <= 6 && (layout ?: 0.0) <= 0.02
            val shapeOk = dd <= REF_MAX_DIM_DIFF || sameMoment || resized
            val near = hd <= REF_MAX_HASH && (layout == null || layout <= REF_MAX_LAYOUT) &&
                chroma <= REF_MAX_CHROMA && luma <= REF_MAX_LUMA && shapeOk
            if (!exact && !near) continue
            val score = if (exact) 100 else {
                val hPart = 1.0 - minOf(hd, 32).toDouble() / 32.0
                val yPart = 1.0 - ((layout ?: 0.0) / REF_MAX_LAYOUT).coerceIn(0.0, 1.0)
                val cPart = 1.0 - (chroma / REF_MAX_CHROMA).coerceIn(0.0, 1.0)
                val lPart = 1.0 - (luma / REF_MAX_LUMA).coerceIn(0.0, 1.0)
                val dPart = (1.0 - dd).coerceIn(0.0, 1.0)
                val bonus = if (sameMoment) 0.08 else 0.0
                val raw = (0.25 * hPart + 0.30 * yPart + 0.20 * cPart +
                    0.10 * lPart + 0.15 * dPart + bonus).coerceIn(0.0, 1.0)
                (raw * 100.0).toInt().coerceIn(0, 99)
            }
            if (score < REF_MIN_SCORE) continue
            out.add(RefHit(c, score, exact, hd, dd, sameMoment))
        }
        return out.sortedWith(compareByDescending<RefHit> { it.exact }.thenByDescending { it.score }).take(limit)
    }

    private fun make(kind: GroupKind, members: List<Item>): Group {
        val sorted = members.sortedByDescending { it.modified }
        val best = members.maxByOrNull { it.quality }!!
        val newest = sorted.first()
        return Group(kind, sorted, best.id, newest.id)
    }
}
