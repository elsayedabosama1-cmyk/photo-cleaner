package org.photocleaner.app.core

/**
 * Immutable ARGB_8888 pixel buffer, same layout as Bitmap.getPixels().
 * Pure Kotlin (no Android imports) so the exact same code runs in JVM tests.
 */
class Pixels(val w: Int, val h: Int, val argb: IntArray) {
    init {
        require(w > 0 && h > 0) { "empty buffer" }
        require(argb.size >= w * h) { "buffer too small: ${argb.size} < ${w * h}" }
    }
}

/** Similarity signals computed from pixels. */
object Signals {

    const val HASH_BITS = 64
    const val CHROMA_BINS = 65 // 8 x 8 chromaticity + one bin for near-black pixels
    const val LAYOUT_BINS = 48 // 4 x 4 grid of mean RGB, kept in the tail of the colour array
    const val COLOR_BINS = CHROMA_BINS + LAYOUT_BINS
    const val LUMA_BINS = 16

    fun luma(c: Int): Double =
        0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)

    /** Area-average downsample to w x h, luma 0..255. */
    fun gray(p: Pixels, w: Int, h: Int): DoubleArray {
        val out = DoubleArray(w * h)
        for (ty in 0 until h) {
            val y0 = ty * p.h / h
            val y1 = maxOf(y0 + 1, (ty + 1) * p.h / h)
            for (tx in 0 until w) {
                val x0 = tx * p.w / w
                val x1 = maxOf(x0 + 1, (tx + 1) * p.w / w)
                var sum = 0.0
                var n = 0
                for (y in y0 until y1) {
                    val row = y * p.w
                    for (x in x0 until x1) {
                        sum += luma(p.argb[row + x])
                        n++
                    }
                }
                out[ty * w + tx] = sum / n
            }
        }
        return out
    }

    /** 64-bit dHash: 9x8 luma, each pixel compared with the neighbour on its right. */
    fun dHash(p: Pixels): Long {
        val g = gray(p, 9, 8)
        var h = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            h = h shl 1
            if (g[y * 9 + x] > g[y * 9 + x + 1]) h = h or 1L
        }
        return h
    }

    /**
     * Colour signal that survives an edit: 8x8 chromaticity (r, g normalised by r+g+b) plus the
     * share of near-black pixels. Brightness/exposure changes barely move it; a different subject
     * or a hue shift moves it a lot.
     */
    fun histogram(p: Pixels): FloatArray {
        val bins = FloatArray(COLOR_BINS)
        var dark = 0
        val n = p.w * p.h
        for (i in 0 until n) {
            val c = p.argb[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val s = r + g + b
            if (s < 45) {
                dark++
            } else {
                val cr = (r * 8 / s).coerceIn(0, 7)
                val cg = (g * 8 / s).coerceIn(0, 7)
                bins[(cr shl 3) or cg] += 1f
            }
        }
        val lit = (n - dark).toFloat()
        if (lit > 0f) for (i in 0 until 64) bins[i] /= lit
        bins[64] = dark.toFloat() / n
        // Colour layout: 4x4 grid of mean RGB. Survives zoom and re-framing far better than a hash.
        val gx = 4
        val gy = 4
        for (cy in 0 until gy) for (cx in 0 until gx) {
            var r = 0.0; var g = 0.0; var b = 0.0; var cnt = 0
            val y0 = cy * p.h / gy; val y1 = maxOf(y0 + 1, (cy + 1) * p.h / gy)
            val x0 = cx * p.w / gx; val x1 = maxOf(x0 + 1, (cx + 1) * p.w / gx)
            for (y in y0 until y1) {
                val row = y * p.w
                for (x in x0 until x1) {
                    val c = p.argb[row + x]
                    r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; cnt++
                }
            }
            val i = CHROMA_BINS + (cy * gx + cx) * 3
            bins[i] = (r / cnt / 255.0).toFloat()
            bins[i + 1] = (g / cnt / 255.0).toFloat()
            bins[i + 2] = (b / cnt / 255.0).toFloat()
        }
        return bins
    }

    /** Mean absolute difference of the 4x4 colour layout: 0 = same palette and placement. */
    fun layoutDistance(a: FloatArray, b: FloatArray): Double? {
        if (a.size < COLOR_BINS || b.size < COLOR_BINS) return null
        var s = 0.0
        for (i in CHROMA_BINS until COLOR_BINS) s += kotlin.math.abs(a[i] - b[i])
        return s / LAYOUT_BINS
    }

    /** Five overlapping windows (whole + four 60% quadrants) so a zoomed crop still finds its source. */
    fun windowHashes(p: Pixels): LongArray {
        val out = LongArray(5)
        out[0] = dHash(p)
        var k = 1
        for (fy in doubleArrayOf(0.0, 0.4)) for (fx in doubleArrayOf(0.0, 0.4)) {
            val w = maxOf(9, (p.w * 0.6).toInt())
            val h = maxOf(8, (p.h * 0.6).toInt())
            val x0 = (fx * p.w).toInt().coerceIn(0, maxOf(0, p.w - w))
            val y0 = (fy * p.h).toInt().coerceIn(0, maxOf(0, p.h - h))
            val buf = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) buf[y * w + x] = p.argb[(y0 + y) * p.w + (x0 + x)]
            out[k++] = dHash(Pixels(w, h, buf))
        }
        return out
    }

    /**
     * Structure at a resolution the 9x8 hash cannot see: a 24x24 grid of mean luma, normalised to
     * mean 0 and unit variance so brightness and contrast changes drop out.
     *
     * The 9x8 hash answers "is the light/dark pattern the same?" and that is all it answers. Two
     * different phone screenshots share the same pattern - a header, a background, rows of text -
     * so the hash calls them equal. This grid keeps the rows and the gaps between glyphs, which is
     * what actually differs between two screens.
     */
    const val STRUCT_GRID = 24

    fun structure(p: Pixels): FloatArray {
        val g = STRUCT_GRID
        val raw = DoubleArray(g * g)
        for (ty in 0 until g) {
            val y0 = ty * p.h / g
            val y1 = maxOf(y0 + 1, (ty + 1) * p.h / g)
            for (tx in 0 until g) {
                val x0 = tx * p.w / g
                val x1 = maxOf(x0 + 1, (tx + 1) * p.w / g)
                var sum = 0.0
                var n = 0
                for (y in y0 until y1) {
                    val row = y * p.w
                    for (x in x0 until x1) {
                        sum += luma(p.argb[row + x])
                        n++
                    }
                }
                raw[ty * g + tx] = sum / n
            }
        }
        var mean = 0.0
        for (v in raw) mean += v
        mean /= raw.size
        var variance = 0.0
        for (v in raw) variance += (v - mean) * (v - mean)
        val sd = kotlin.math.sqrt(variance / raw.size).coerceAtLeast(1e-6)
        return FloatArray(raw.size) { ((raw[it] - mean) / sd).toFloat() }
    }

    /** Mean absolute difference between two structures, in standard deviations. 0 = same picture. */
    fun structDistance(a: FloatArray?, b: FloatArray?): Double? {
        if (a == null || b == null || a.isEmpty() || a.size != b.size) return null
        var sum = 0.0
        for (i in a.indices) sum += kotlin.math.abs(a[i] - b[i])
        return sum / a.size
    }

    /**
     * Share of pixels that are almost white or almost black: the flat background a screenshot or a
     * photographed document is made of. A camera picture is close to zero.
     */
    fun flatShare(p: Pixels): Double {
        var flat = 0
        for (c in p.argb) {
            val v = luma(c)
            if (v >= 240.0 || v <= 20.0) flat++
        }
        return flat.toDouble() / p.argb.size
    }

    /** Screenshots and document photos: flat background, thin dark marks, same layout every time. */
    const val FLAT_SHARE = 0.55

    fun looksLikeScreenshot(p: Pixels): Boolean = flatShare(p) >= FLAT_SHARE

    /** 16-bin luma histogram, normalised. Kept apart from the chroma signal on purpose. */
    fun lumaHistogram(p: Pixels): FloatArray {
        val bins = FloatArray(LUMA_BINS)
        val n = p.w * p.h
        for (i in 0 until n) {
            val v = luma(p.argb[i])
            val b = (v * LUMA_BINS / 256.0).toInt().coerceIn(0, LUMA_BINS - 1)
            bins[b] += 1f
        }
        val inv = 1f / n
        for (i in bins.indices) bins[i] *= inv
        return bins
    }

    /** Total-variation distance between two normalised histograms: 0 (identical) .. 1. */
    fun histDistance(a: FloatArray, b: FloatArray): Double {
        var s = 0.0
        for (i in a.indices) s += kotlin.math.abs(a[i] - b[i])
        return 0.5 * s
    }

    /** Distance over the chromaticity bins only (index 0..63); brightness-insensitive. */
    fun chromaDistance(a: FloatArray, b: FloatArray): Double {
        var s = 0.0
        for (i in 0 until 64) s += kotlin.math.abs(a[i] - b[i])
        return 0.5 * s
    }

    /** Difference in the share of near-black pixels (bin 64). */
    fun darkShareDiff(a: FloatArray, b: FloatArray): Double =
        kotlin.math.abs(a[64].toDouble() - b[64].toDouble())

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    fun aspect(w: Int, h: Int): Double = if (w <= 0) 0.0 else h.toDouble() / w

    fun aspectDiff(aW: Int, aH: Int, bW: Int, bH: Int): Double {
        val a = aspect(aW, aH)
        val b = aspect(bW, bH)
        if (a <= 0.0 || b <= 0.0) return 1.0
        return kotlin.math.abs(a - b) / maxOf(a, b)
    }

    /**
     * The densest rectangle of non-flat pixels: the picture inside a screenshot's chrome.
     *
     * A screenshot of a photo shares almost nothing with the photo at the whole-frame level - the
     * frame has white bars, a header and a caption, so the hash, the colour mix and the shape all
     * move. The picture itself is still there, as a dense block of pixels: rows that are mostly
     * covered by non-flat pixels, and inside them the columns that are too. One pass for the rows,
     * one for the columns, so the cost is a thumbnail read and nothing more.
     *
     * Returns intArrayOf(x0, y0, x1, y1) with an exclusive end, or null when no block stands out.
     */
    fun contentBox(p: Pixels): IntArray? {
        val hi = 235.0
        val lo = 20.0
        val rows = IntArray(p.h)
        var lit = 0
        for (y in 0 until p.h) {
            var n = 0
            val row = y * p.w
            for (x in 0 until p.w) {
                val v = luma(p.argb[row + x])
                if (v < hi && v > lo) n++
            }
            rows[y] = n
            lit += n
        }
        if (lit.toDouble() / (p.w * p.h) < 0.12) return null
        val band = longestRun(rows, p.w * 0.5) ?: return null
        val y0 = band.first
        val y1 = band.second
        if (y1 - y0 < p.h * 0.12) return null
        val cols = IntArray(p.w)
        for (y in y0 until y1) {
            val row = y * p.w
            for (x in 0 until p.w) {
                val v = luma(p.argb[row + x])
                if (v < hi && v > lo) cols[x]++
            }
        }
        val across = longestRun(cols, (y1 - y0) * 0.5) ?: return null
        val x0 = across.first
        val x1 = across.second
        if (x1 - x0 < p.w * 0.12) return null
        return intArrayOf(x0, y0, x1, y1)
    }

    /** The longest run of positions whose count reaches [minCount], as start (inclusive) to end. */
    private fun longestRun(counts: IntArray, minCount: Double): Pair<Int, Int>? {
        var best = 0
        var bestStart = -1
        var run = 0
        var start = 0
        for (i in counts.indices) {
            if (counts[i] >= minCount) {
                if (run == 0) start = i
                run++
                if (run > best) {
                    best = run
                    bestStart = start
                }
            } else {
                run = 0
            }
        }
        if (best == 0 || bestStart < 0) return null
        return bestStart to bestStart + best
    }

    /**
     * The three signals of a screenshot's content box, so a screenshot of a photo can be compared
     * with that photo. Null when the frame holds no clear block (an ordinary camera picture).
     */
    fun boxSignals(p: Pixels): Triple<Long, FloatArray, FloatArray>? {
        val box = contentBox(p) ?: return null
        val c = crop(p, box)
        return Triple(dHash(c), histogram(c), lumaHistogram(c))
    }

    /** The pixels inside [box] as their own buffer, so the box can be hashed like any picture. */
    fun crop(p: Pixels, box: IntArray): Pixels {
        val x0 = box[0]
        val y0 = box[1]
        val x1 = box[2].coerceAtMost(p.w)
        val y1 = box[3].coerceAtMost(p.h)
        val w = (x1 - x0).coerceAtLeast(1)
        val h = (y1 - y0).coerceAtLeast(1)
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val src = (y0 + y) * p.w + x0
            val dst = y * w
            for (x in 0 until w) out[dst + x] = p.argb[src + x]
        }
        return Pixels(w, h, out)
    }
}
