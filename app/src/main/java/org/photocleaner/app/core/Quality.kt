package org.photocleaner.app.core

import kotlin.math.abs
import kotlin.math.ln

/**
 * Composite quality score. Every component is 0..1 (1 = best) so the UI can explain
 * which factor made one photo win over its group-mates.
 */
data class Quality(
    val sharpness: Double,
    val exposure: Double,
    val resolution: Double,
    val noise: Double,
    val laplacianVar: Double,
    val noiseSigma: Double,
    val meanLuma: Double,
    val megapixels: Double
) {
    val total: Double
        get() = 0.40 * sharpness + 0.20 * exposure + 0.25 * resolution + 0.15 * noise
}

object QualityScorer {

    const val ANALYSIS = 256

    /** Laplacian variance below this reads as blurred on a 256px analysis grid. */
    private const val VAR_BLUR = 16.0
    /** Laplacian variance at or above this reads as fully sharp. */
    private const val VAR_SHARP = 700.0

    private fun clamp01(v: Double) = if (v < 0.0) 0.0 else if (v > 1.0) 1.0 else v

    /** Variance of the 4-neighbour Laplacian: the classic blur measure. */
    fun laplacianVariance(g: DoubleArray, w: Int, h: Int): Double {
        var sum = 0.0
        var sq = 0.0
        var cnt = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val l = 4 * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w]
            sum += l
            sq += l * l
            cnt++
        }
        if (cnt == 0) return 0.0
        val mean = sum / cnt
        return sq / cnt - mean * mean
    }

    /**
     * Noise estimate that ignores edges: residuals against the local 3x3 mean, taken at the 30th
     * percentile (edges sit in the tail, grain sits at the bottom), scaled for a Gaussian.
     */
    fun noiseSigma(g: DoubleArray, w: Int, h: Int): Double {
        val res = DoubleArray(maxOf(0, (w - 2) * (h - 2)))
        var k = 0
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val m = (g[i - 1] + g[i + 1] + g[i - w] + g[i + w] + g[i]) / 5.0
            res[k++] = abs(g[i] - m)
        }
        if (k == 0) return 0.0
        res.sort()
        return res[(k * 0.30).toInt().coerceIn(0, k - 1)] * 1.253
    }

    fun score(g: DoubleArray, w: Int, h: Int, srcW: Int, srcH: Int): Quality {
        val varL = laplacianVariance(g, w, h)
        val sigma = noiseSigma(g, w, h)
        var mean = 0.0
        var clipped = 0
        for (v in g) {
            mean += v
            if (v <= 4.0 || v >= 251.0) clipped++
        }
        mean /= g.size
        val clippedFrac = clipped.toDouble() / g.size
        val mp = srcW.toDouble() * srcH / 1_000_000.0

        val sharpness = clamp01((ln(1.0 + varL) - ln(1.0 + VAR_BLUR)) / (ln(1.0 + VAR_SHARP) - ln(1.0 + VAR_BLUR)))
        val exposure = clamp01(1.0 - 2.2 * abs(mean / 255.0 - 0.5) - 2.0 * clippedFrac)
        val resolution = clamp01(ln(1.0 + mp) / ln(13.0))
        val noise = clamp01(1.0 / (1.0 + (sigma / 5.0) * (sigma / 5.0)))
        return Quality(sharpness, exposure, resolution, noise, varL, sigma, mean, mp)
    }

    fun of(p: Pixels, srcW: Int, srcH: Int): Quality {
        val w = minOf(ANALYSIS, p.w)
        val h = minOf(ANALYSIS, p.h)
        return score(Signals.gray(p, w, h), w, h, srcW, srcH)
    }
}
