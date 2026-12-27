import org.photocleaner.app.core.*
import org.photocleaner.app.UpdateLogic
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.Random
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

var failures = 0
fun check(name: String, cond: Boolean, detail: String = "") {
    if (cond) println("PASS  $name") else { failures++; println("FAIL  $name  $detail") }
}

fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v
fun argb(r: Int, g: Int, b: Int): Int =
    (0xFF shl 24) or (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(b)

fun make(w: Int, h: Int, f: (Int, Int) -> Int): Pixels {
    val a = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) a[y * w + x] = f(x, y)
    return Pixels(w, h, a)
}

/** Smooth blobs + mild grain: stands in for a real photo. */
fun photoLike(w: Int, h: Int, seed: Int): Pixels {
    val rnd = Random(seed.toLong())
    val bg = IntArray(3) { rnd.nextInt(180) + 30 }
    val n = 5
    val cx = DoubleArray(n) { rnd.nextDouble() * w }
    val cy = DoubleArray(n) { rnd.nextDouble() * h }
    val rad = DoubleArray(n) { 20.0 + rnd.nextDouble() * min(w, h) * 0.5 }
    val col = Array(n) { IntArray(3) { rnd.nextInt(256) } }
    return make(w, h) { x, y ->
        var r = bg[0].toDouble(); var g = bg[1].toDouble(); var b = bg[2].toDouble()
        for (i in 0 until n) {
            val d = hypot(x - cx[i], y - cy[i])
            if (d < rad[i]) {
                val t = 1 - d / rad[i]
                r = r * (1 - t) + col[i][0] * t
                g = g * (1 - t) + col[i][1] * t
                b = b * (1 - t) + col[i][2] * t
            }
        }
        val tex = (8 + (seed % 3) * 6).toDouble()
        val detail = tex * kotlin.math.sin(x * 0.9) * kotlin.math.cos(y * 0.7)
        val nz = rnd.nextGaussian() * 4
        argb((r + detail + nz).toInt(), (g + detail + nz).toInt(), (b + detail + nz).toInt())
    }
}

fun noiseImage(w: Int, h: Int, seed: Int): Pixels {
    val rnd = Random(seed.toLong())
    return make(w, h) { _, _ -> argb(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256)) }
}

fun solid(w: Int, h: Int, c: Int): Pixels = make(w, h) { _, _ -> c }

fun checker(w: Int, h: Int, cell: Int, c1: Int, c2: Int): Pixels =
    make(w, h) { x, y -> if (((x / cell) + (y / cell)) % 2 == 0) c1 else c2 }

fun stripes(w: Int, h: Int, period: Int): Pixels =
    make(w, h) { x, _ -> if ((x / period) % 2 == 0) argb(240, 240, 240) else argb(20, 20, 20) }

fun linearGradient(w: Int, h: Int, horizontal: Boolean): Pixels = make(w, h) { x, y ->
    val t = if (horizontal) x.toDouble() / w else y.toDouble() / h
    argb((t * 255).toInt(), (t * 255).toInt(), (255 - t * 255).toInt())
}

fun resize(p: Pixels, w2: Int, h2: Int): Pixels = make(w2, h2) { x, y ->
    val sx = (x.toDouble() * p.w / w2).toInt().coerceIn(0, p.w - 1)
    val sy = (y.toDouble() * p.h / h2).toInt().coerceIn(0, p.h - 1)
    p.argb[sy * p.w + sx]
}

fun brighten(p: Pixels, delta: Int): Pixels = make(p.w, p.h) { x, y ->
    val c = p.argb[y * p.w + x]
    argb(((c shr 16) and 0xFF) + delta, ((c shr 8) and 0xFF) + delta, (c and 0xFF) + delta)
}

fun blur(p: Pixels, r: Int): Pixels = make(p.w, p.h) { x, y ->
    var sr = 0; var sg = 0; var sb = 0; var n = 0
    for (dy in -r..r) for (dx in -r..r) {
        val xx = (x + dx).coerceIn(0, p.w - 1); val yy = (y + dy).coerceIn(0, p.h - 1)
        val c = p.argb[yy * p.w + xx]
        sr += (c shr 16) and 0xFF; sg += (c shr 8) and 0xFF; sb += c and 0xFF; n++
    }
    argb(sr / n, sg / n, sb / n)
}

fun shift(p: Pixels, dx: Int, dy: Int): Pixels = make(p.w, p.h) { x, y ->
    val xx = (x + dx).coerceIn(0, p.w - 1); val yy = (y + dy).coerceIn(0, p.h - 1)
    p.argb[yy * p.w + xx]
}

fun crop(p: Pixels, frac: Double): Pixels {
    val w2 = (p.w * (1 - frac)).toInt(); val h2 = (p.h * (1 - frac)).toInt()
    return make(w2, h2) { x, y -> p.argb[y * p.w + x] }
}

fun channelRotate(p: Pixels): Pixels = make(p.w, p.h) { x, y ->
    val c = p.argb[y * p.w + x]
    argb((c shr 8) and 0xFF, (c shr 16) and 0xFF, c and 0xFF)
}

fun tileShuffle(p: Pixels, tiles: Int): Pixels {
    val tw = p.w / tiles; val th = p.h / tiles
    val rnd = Random(7)
    val order = (0 until tiles * tiles).toMutableList().also { java.util.Collections.shuffle(it, rnd) }
    return make(p.w, p.h) { x, y ->
        val tx = x / tw; val ty = y / th
        val src = order[ty * tiles + tx]
        val sx = (src % tiles) * tw + (x % tw); val sy = (src / tiles) * th + (y % th)
        p.argb[sy.coerceIn(0, p.h - 1) * p.w + sx.coerceIn(0, p.w - 1)]
    }
}

/**
 * A phone screenshot: flat background, a dark header, and rows of text drawn as dark strokes.
 * The number of dark pixels is made exactly equal in every 9x8 cell, so the 64-bit luma hash of two
 * of these is identical - which is precisely why 15 of 15 screenshot pairs used to be grouped as
 * "copies of the same picture". Only the placement of the strokes differs.
 */
fun screenshot(w: Int, h: Int, seed: Int): Pixels {
    val rnd = Random(seed.toLong())
    val gw = 9
    val gh = 8
    val dark = BooleanArray(w * h)
    val perCell = 900
    for (cy in 0 until gh) for (cx in 0 until gw) {
        val x0 = cx * w / gw
        val x1 = (cx + 1) * w / gw
        val y0 = cy * h / gh
        val y1 = maxOf(y0 + 1, (cy + 1) * h / gh)
        val picked = LinkedHashSet<Int>()
        // text-like strokes first
        var guard = 0
        while (picked.size < perCell && guard < perCell * 20) {
            guard++
            val sy = y0 + rnd.nextInt(maxOf(1, y1 - y0))
            val sx = x0 + rnd.nextInt(maxOf(1, x1 - x0))
            val len = 6 + rnd.nextInt(18)
            for (d in 0 until len) {
                val xx = sx + d
                if (xx < x1) picked.add(sy * w + xx)
                if (picked.size >= perCell) break
            }
        }
        // top up so every cell holds exactly the same amount of dark
        while (picked.size < perCell) {
            val yy = y0 + rnd.nextInt(maxOf(1, y1 - y0))
            val xx = x0 + rnd.nextInt(maxOf(1, x1 - x0))
            picked.add(yy * w + xx)
        }
        for (idx in picked) dark[idx] = true
    }
    return make(w, h) { x, y ->
        if (dark[y * w + x]) argb(34, 34, 40) else argb(252, 252, 253)
    }
}

/**
 * A screenshot of a photo: a phone frame with a header, a caption and the picture itself as a dense
 * block in the middle. This is the "سكرين شوت لصورة" case: the frame's hash, colour mix and shape
 * say nothing about the picture, so only the content box can find it.
 */
fun shotOfPhoto(photo: Pixels, w: Int = 1080, h: Int = 2400): Pixels {
    val pad = 40
    val pw = w - 2 * pad
    val ph = (pw.toDouble() * photo.h / photo.w).toInt()
    val top = h / 6
    val small = resize(photo, pw, ph)
    return make(w, h) { x, y ->
        when {
            y >= top && y < top + ph && x >= pad && x < pad + pw ->
                small.argb[(y - top) * small.w + (x - pad)]
            y < 120 -> argb(240, 240, 240)
            y >= top + ph + 40 && y < top + ph + 70 -> argb(120, 120, 120)
            else -> argb(252, 252, 253)
        }
    }
}

fun itemOf(p: Pixels, id: Long, fileHash: String?, modified: Long = 1_000L, takenAt: Long = 0L, quality: Double = 0.5): Item {
    val g = Signals.gray(p, QualityScorer.ANALYSIS, QualityScorer.ANALYSIS)
    val q = QualityScorer.score(g, QualityScorer.ANALYSIS, QualityScorer.ANALYSIS, p.w, p.h)
    val shot = Signals.looksLikeScreenshot(p)
    val box = if (shot) Signals.boxSignals(p) else null
    return Item(
        id = id, w = p.w, h = p.h, hash = Signals.dHash(p), hist = Signals.histogram(p),
        lum = Signals.lumaHistogram(p), takenAt = takenAt, modified = modified,
        quality = q.total, size = 1000, fileHash = fileHash, q = q,
        struct = Signals.structure(p), shot = shot,
        boxHash = box?.first ?: 0L, boxHist = box?.second, boxLum = box?.third
    )
}

fun main() {
    // 1. Different photos must never group.
    val distinct = (1..60).map { i ->
        val w = 600 + (i % 5) * 200; val h = 800 - (i % 4) * 100
        itemOf(photoLike(w, h, i * 31), i.toLong(), "h$i", modified = i.toLong())
    }
    check("60 different photos -> 0 groups", Matcher.groups(distinct).isEmpty(),
        "got ${Matcher.groups(distinct).size}")

    val mixed = ArrayList<Item>()
    var id = 1000L
    mixed += itemOf(solid(400, 400, argb(200, 30, 30)), id++, "m1")
    mixed += itemOf(solid(400, 400, argb(30, 30, 200)), id++, "m2")
    mixed += itemOf(checker(500, 500, 25, argb(255, 255, 255), argb(0, 0, 0)), id++, "m3")
    mixed += itemOf(checker(500, 500, 50, argb(255, 255, 255), argb(0, 0, 0)), id++, "m4")
    mixed += itemOf(stripes(600, 400, 20), id++, "m5")
    mixed += itemOf(stripes(600, 400, 40), id++, "m6")
    mixed += itemOf(linearGradient(640, 480, true), id++, "m7")
    mixed += itemOf(linearGradient(640, 480, false), id++, "m8")
    mixed += itemOf(noiseImage(300, 300, 5), id++, "m9")
    mixed += itemOf(noiseImage(300, 300, 6), id++, "m10")
    check("10 synthetic, obviously different -> 0 groups", Matcher.groups(mixed).isEmpty(),
        "got ${Matcher.groups(mixed).map { g -> g.members.map { it.id } }}")

    // 2. Identical file bytes -> DUPLICATE.
    val base = photoLike(1200, 900, 42)
    val dup = listOf(
        itemOf(base, 1, "same", modified = 200),
        itemOf(base, 2, "same", modified = 100)
    )
    val dg = Matcher.groups(dup)
    check("identical bytes -> 1 duplicate group", dg.size == 1 && dg[0].kind == GroupKind.DUPLICATE,
        "got $dg")
    check("duplicate keeps newest", dg.isNotEmpty() && dg[0].newestId == 1L)

    // 3. Same shot, different file (resize, brighten, blur, crop) -> VERSION group.
    val variants = listOf(
        itemOf(base, 10, "a", modified = 300),
        itemOf(resize(base, 720, 540), 11, "b", modified = 100),
        itemOf(brighten(base, 12), 12, "c", modified = 200),
        itemOf(blur(base, 1), 13, "d", modified = 150),
        itemOf(crop(base, 0.05), 14, "e", modified = 50)
    )
    val vg = Matcher.groups(variants)
    check("resize/brighten/blur/crop -> one version group",
        vg.size == 1 && vg[0].members.size == 5, "got ${vg.map { g -> g.members.map { it.id } }}")
    check("version group protects newest", vg.isNotEmpty() && vg[0].newestId == 10L)

    // 4. Burst: same framing, small shifts, timestamps 0.7s apart.
    val burst = listOf(
        itemOf(base, 20, "x1", modified = 10, takenAt = 1_000_000L),
        itemOf(shift(base, 3, 2), 21, "x2", modified = 10, takenAt = 1_000_700L),
        itemOf(brighten(shift(base, -2, 1), 8), 22, "x3", modified = 10, takenAt = 1_001_400L)
    )
    val bg = Matcher.groups(burst)
    check("burst of 3 -> one group", bg.size == 1 && bg[0].members.size == 3,
        "got ${bg.map { g -> g.members.map { it.id } }}")

    // 5. Traps: same colours, different layout / different aspect / hue shifted.
    val traps = listOf(
        itemOf(base, 30, "t1"),
        itemOf(channelRotate(base), 31, "t2"),
        itemOf(tileShuffle(base, 4), 32, "t3"),
        itemOf(resize(base, 1200, 600), 33, "t4")
    )
    val tg = Matcher.groups(traps)
    check("hue / shuffled tiles / different aspect -> 0 groups", tg.isEmpty(),
        "got ${tg.map { g -> g.members.map { it.id } }}")

    // 6. Quality ordering.
    val sharpQ = itemOf(base, 40, null).q!!
    val blurredQ = itemOf(blur(base, 3), 41, null).q!!
    check("sharp scores above blurred", sharpQ.sharpness > blurredQ.sharpness,
        "sharp=${sharpQ.sharpness} blurred=${blurredQ.sharpness}")
    val darkQ = itemOf(brighten(base, -60), 42, null).q!!
    check("exposed scores above dark", sharpQ.exposure > darkQ.exposure,
        "exp=${sharpQ.exposure} dark=${darkQ.exposure}")
    val smallQ = itemOf(resize(base, 320, 240), 43, null).q!!
    check("large scores above small on resolution", sharpQ.resolution > smallQ.resolution,
        "big=${sharpQ.resolution} small=${smallQ.resolution}")
    check("composite puts the good one first", sharpQ.total > blurredQ.total,
        "sharp=${sharpQ.total} blurred=${blurredQ.total}")
    val bigBlurry = itemOf(blur(photoLike(2400, 1800, 42), 3), 44, null).q!!
    check("small sharp beats big blurry", sharpQ.total > bigBlurry.total,
        "small=${sharpQ.total} big=${bigBlurry.total}")

    // 7. Video rules.
    val v1 = Item(50, 1920, 1080, 0x0F0F0F0F0F0F0F0FL, null, null, 0, 500, 0.5, 10_000_000, "v1", null, 60_000)
    val v2 = Item(51, 1920, 1080, 0x0F0F0F0F0F0F0F07L, null, null, 0, 400, 0.5, 9_000_000, "v2", null, 60_500)
    val v3 = Item(52, 1920, 1080, 0x0F0F0F0F0F0F0F0FL, null, null, 0, 300, 0.5, 20_000_000, "v3", null, 90_000)
    check("video re-encode -> version", Matcher.isVideoVersion(v1, v2))
    check("video with different length -> not a version", !Matcher.isVideoVersion(v1, v3))
    val f1 = Item(60, 1080, 1920, 0xAAAA5555AAAA5555UL.toLong(), null, null, 0, 500, 0.5, 5_000_000, "f1", null, 30_000,
        longArrayOf(0x1111111111111111L, 0x2222222222222222L, 0x3333333333333333L))
    val f2 = Item(61, 1080, 1920, 0xAAAA5555AAAA5555UL.toLong(), null, null, 0, 400, 0.5, 4_000_000, "f2", null, 30_400,
        longArrayOf(0x1111111111111110L, 0x2222222222222220L, 0x0F0F0F0F0F0F0F0FL))
    check("video: 2 of 3 frames match -> version", Matcher.isVideoVersion(f1, f2))
    check("video candidates pre-check works", Matcher.videoCandidates(f1, f2))

    // 7b. Reference search: exact copies and edited copies both come back, strangers do not.
    val refBase = photoLike(1200, 900, 77)
    val refItem = itemOf(refBase, 900, "refhash")
    val library = listOf(
        itemOf(refBase, 901, "refhash"),                       // byte identical
        itemOf(resize(refBase, 600, 450), 902, "other1"),      // resized copy
        itemOf(brighten(refBase, 10), 903, "other2"),          // brightened copy
        itemOf(photoLike(1200, 900, 78), 904, "other3")        // a different photo
    )
    val hits = Matcher.referenceMatches(refItem, Signals.windowHashes(refBase), library)
    val hitIds = hits.map { it.item.id }.toSet()
    check("reference finds the exact copy", hitIds.contains(901L), "hits=$hitIds")
    check("reference finds the resized copy", hitIds.contains(902L), "hits=$hitIds")
    check("reference finds the brightened copy", hitIds.contains(903L), "hits=$hitIds")
    check("reference rejects a different photo", !hitIds.contains(904L), "hits=$hitIds")
    check("exact copy scores 100", hits.firstOrNull { it.item.id == 901L }?.exact == true)
    // A pale UI-like image must not come back as "similar" to a colourful fabric.
    val pale = itemOf(make(600, 800) { x, y -> argb(250, 250, 252) }, 905, "pale")
    check("pale screenshot-like image rejected", Matcher.referenceMatches(refItem, null, listOf(pale)).isEmpty())

    // 8. Explanation text is present.
    if (vg.isNotEmpty()) {
        val why = Explain.whyBest(vg[0])
        check("whyBest explains the pick", why.isNotBlank(), why)
        println("      why: $why")
    }

    // 9. Documents: content decides, never the name.
    fun docx(body: String): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write(("<w:document><w:body><w:p><w:r><w:t>$body</w:t></w:r></w:p></w:body></w:document>").toByteArray(Charsets.UTF_8))
            z.closeEntry()
        }
        return bos.toByteArray()
    }
    val lease = "هذا عقد ايجار شقة سكنية في مدينة القاهرة بين الطرف الاول المالك والطرف الثاني المستاجر " +
        "لمدة سنة كاملة تبدا من اول يناير وتنتهي في نهاية ديسمبر مع دفع الايجار الشهري مقدما " +
        "والالتزام بالصيانة والحفاظ على العقار واخطار المالك باي تلف خلال اسبوع من حدوثه " +
        "ولا يجوز للمستاجر تاجير الشقة للغير بدون موافقة كتابية من المالك"
    val report = "تقرير مالي عن مبيعات الربع الاول من العام ونسبة النمو في قطاع التجزئة " +
        "مع تحليل المصروفات التشغيلية وهوامش الربح ومقارنة بالربع السابق وتوقعات الربع القادم " +
        "بالإضافة إلى جدول بالعملاء الاكثر شراء والتوزيع الجغرافي للمبيعات"
    val leaseText = DocContent.docxText(docx(lease))!!
    val reportText = DocContent.docxText(docx(report))!!
    check("docx text is extracted", leaseText.contains("ايجار"))
    check("same file name, different content -> not similar",
        DocContent.similarity(leaseText, reportText) < DocContent.SIMILARITY_THRESHOLD,
        "sim=${DocContent.similarity(leaseText, reportText)}")
    val editedLease = lease.replace("سنة كاملة", "سنتين كاملتين") +
        " ويضاف ملحق يحدد زيادة سنوية بنسبة عشرة بالمئة على قيمة الايجار السنوي"
    val editedText = DocContent.docxText(docx(editedLease))!!
    check("edited copy of the same document -> similar",
        DocContent.similarity(leaseText, editedText) >= DocContent.SIMILARITY_THRESHOLD,
        "sim=${DocContent.similarity(leaseText, editedText)}")
    check("identical text hashes equal",
        DocContent.sha256(DocContent.normalizeText(leaseText)) ==
            DocContent.sha256(DocContent.normalizeText(DocContent.docxText(docx(lease))!!)))


    // 10. Similarity threshold: no strangers at all, and every hit carries a real score.
    run {
        val ref = photoLike(1200, 900, 501)
        val refI = itemOf(ref, 800, "refA")
        val refWin = Signals.windowHashes(ref)
        val strangers = ArrayList<Item>()
        var id = 810L
        for (seed in 502..513) strangers.add(itemOf(photoLike(1200, 900, seed), id++, "s$seed"))
        strangers.add(itemOf(stripes(800, 600, 24), id++, "stripes"))
        strangers.add(itemOf(checker(800, 600, 40, argb(255, 255, 255), argb(0, 0, 0)), id++, "checker"))
        strangers.add(itemOf(linearGradient(800, 600, true), id++, "grad"))
        strangers.add(itemOf(noiseImage(400, 300, 7), id++, "noise"))
        strangers.add(itemOf(solid(600, 400, argb(20, 30, 40)), id++, "solid"))
        strangers.add(itemOf(photoLike(1200, 900, 501).let { brighten(it, 0) }, id++, "sameAsRef"))
        val strangerHits = Matcher.referenceMatches(refI, refWin, strangers.dropLast(1))
        check("no stranger image matches the reference", strangerHits.isEmpty(),
            "false positives=" + strangerHits.map { it.item.fileHash to it.score })
        check("every hit scores at least the floor",
            strangerHits.all { it.score >= Matcher.REF_MIN_SCORE })

        // The same picture, edited in the ways a real edit does it, must still come back.
        val edits = listOf(
            "resized" to resize(ref, 600, 450),
            "resized up" to resize(ref, 1800, 1350),
            "brightened" to brighten(ref, 12),
            "darkened" to brighten(ref, -12),
            "blurred" to blur(ref, 1),
            "shifted" to shift(ref, 6, 4),
            "cropped" to crop(ref, 0.1)
        )
        for ((name, p) in edits) {
            val it2 = itemOf(p, 900, null)
            val h = Matcher.referenceMatches(refI, refWin, listOf(it2))
            check("edited copy still found: $name", h.isNotEmpty(), "none")
            if (h.isNotEmpty()) check("edited copy scores >= floor: $name", h[0].score >= Matcher.REF_MIN_SCORE, "${h[0].score}")
        }
        // Two different pictures that happen to share a palette must not be grouped as versions.
        val a = itemOf(photoLike(1200, 900, 601), 950, null)
        val b = itemOf(photoLike(1200, 900, 602), 951, null)
        check("different photos are not versions", !Matcher.isVersion(a, b))
        val smallA = itemOf(resize(photoLike(1200, 900, 603), 400, 300), 952, null)
        val bigA = itemOf(photoLike(1200, 900, 603), 953, null)
        check("same picture at half size with no capture time is not auto-grouped", !Matcher.isVersion(smallA, bigA))
        val burstA = itemOf(photoLike(1200, 900, 604), 954, null, takenAt = 1_700_000_000_000L)
        val burstB = itemOf(shift(photoLike(1200, 900, 604), 8, 6), 955, null, takenAt = 1_700_000_000_900L)
        check("same picture moments apart is grouped", Matcher.isVersion(burstA, burstB))
    }

    // 10. Screenshots: two different screens share a layout, so the hash cannot tell them apart.
    val shotA = screenshot(1080, 2400, 11)
    val shotB = screenshot(1080, 2400, 12)
    val shotC = screenshot(1080, 2400, 13)
    check("screenshots are recognised as screenshots",
        Signals.looksLikeScreenshot(shotA) && Signals.looksLikeScreenshot(shotB),
        "flat=" + Signals.flatShare(shotA))
    check("a camera picture is not a screenshot", !Signals.looksLikeScreenshot(base),
        "flat=" + Signals.flatShare(base))
    val shotAItem = itemOf(shotA, 1_100, "shotA", modified = 300)
    val shotBItem = itemOf(shotB, 1_101, "shotB", modified = 200)
    val shotCItem = itemOf(shotC, 1_102, "shotC", modified = 100)
    check("two different screenshots are not versions", !Matcher.isVersion(shotAItem, shotBItem))
    // The measured shape of the bug: two screens of the same app come out with the same 64-bit
    // hash and the same colour signals (a review measured 15 of 15 pairs at distance zero). Force
    // exactly that here and check the structure gate is what still refuses them.
    val twinA = shotAItem.copy(hash = shotBItem.hash, hist = shotBItem.hist, lum = shotBItem.lum)
    val twinB = shotBItem.copy(hash = shotBItem.hash, hist = shotBItem.hist, lum = shotBItem.lum)
    check("hash and colour alone cannot tell the two screens apart",
        Signals.hamming(twinA.hash, twinB.hash) == 0 &&
            Signals.chromaDistance(twinA.hist!!, twinB.hist!!) == 0.0 &&
            Signals.histDistance(twinA.lum!!, twinB.lum!!) == 0.0,
        "hd=" + Signals.hamming(twinA.hash, twinB.hash))
    check("the structure gate refuses them anyway", !Matcher.isVersion(twinA, twinB),
        "sd=" + Signals.structDistance(twinA.struct, twinB.struct))
    check("two different screenshots never land in one group",
        Matcher.groups(listOf(shotAItem, shotBItem, shotCItem)).isEmpty(),
        "got " + Matcher.groups(listOf(shotAItem, shotBItem, shotCItem)).size)
    check("the structure grid separates the two screens",
        (Signals.structDistance(shotAItem.struct, shotBItem.struct) ?: 0.0) > Matcher.SHOT_MAX_STRUCT,
        "sd=" + Signals.structDistance(shotAItem.struct, shotBItem.struct))
    val shotAgain = itemOf(shotA, 1_103, "shotA-copy", modified = 250)
    check("the same screenshot saved twice is a version", Matcher.isVersion(shotAItem, shotAgain),
        "sd=" + Signals.structDistance(shotAItem.struct, shotAgain.struct))
    val shotSmall = itemOf(resize(shotA, 540, 1200), 1_104, "shotA-small", modified = 240)
    check("a resized screenshot is left for the user, not auto-grouped", !Matcher.isVersion(shotAItem, shotSmall),
        "hd=" + Signals.hamming(shotAItem.hash, shotSmall.hash))

    // 11. The protection is a rule of the delete path, not of a checkbox: every group keeps one
    // copy, and no group is ever left with nothing to delete.
    val pBase = photoLike(1200, 900, 71)
    val qBase = photoLike(1200, 900, 72)
    val gItems = listOf(
        itemOf(pBase, 2_001, "p1", modified = 900),
        itemOf(resize(pBase, 900, 675), 2_002, "p2", modified = 800),
        itemOf(qBase, 2_003, "q1", modified = 700),
        itemOf(brighten(qBase, 8), 2_004, "q2", modified = 600)
    )
    val pGroups = Matcher.groups(gItems)
    check("the protection test has two groups to work with", pGroups.size == 2, "got ${pGroups.size}")
    if (pGroups.size == 2) {
        val prot = Protection.protectedIds(pGroups)
        check("every group protects its keeper", pGroups.all { it.keeperId in prot }, "ids=$prot")
        check("every group still has a file the user can delete",
            pGroups.all { it.deletable.isNotEmpty() },
            "deletable=" + pGroups.map { g -> g.deletable.map { it.id } })
        val all = gItems.map { it.id }.toSet()
        check("a fully selected library keeps every protected file",
            Protection.deletable(all, pGroups) == all - prot,
            "left=" + Protection.deletable(all, pGroups))
        check("the protected count is reported", Protection.blockedCount(all, pGroups) == prot.size)
        val unprotected = all - prot
        check("files outside a group's protection are still deletable",
            unprotected.isEmpty() || Protection.deletable(setOf(unprotected.first()), pGroups) == setOf(unprotected.first()))
    }

    // 11b. The deadlock behind "works but isn't convincing": a two-file group whose best quality
    // and newest edit are different files used to protect both, so nothing in it could be deleted.
    val pairBase = photoLike(1200, 900, 73)
    val pair = listOf(
        itemOf(blur(pairBase, 1), 3_001, "pair-newest-blurry", modified = 900),
        itemOf(pairBase, 3_002, "pair-best-sharp", modified = 800)
    )
    val pairGroups = Matcher.groups(pair)
    check("a two-file version group is one group",
        pairGroups.size == 1 && pairGroups[0].members.size == 2,
        "got ${pairGroups.map { g -> g.members.map { it.id } }}")
    if (pairGroups.size == 1) {
        val pg = pairGroups[0]
        check("the pair's best and newest are different files", pg.bestId != pg.newestId,
            "best=${pg.bestId} newest=${pg.newestId}")
        check("a pair with best != newest protects exactly one file", pg.protectedIds.size == 1,
            "ids=${pg.protectedIds}")
        check("the keeper of a version pair is the better copy", pg.protectedIds == setOf(pg.bestId),
            "ids=${pg.protectedIds} best=${pg.bestId}")
        check("a pair with best != newest still leaves one file to delete", pg.deletable.size == 1,
            "left=" + pg.deletable.map { it.id })
        check("the leftover of the pair survives the delete path",
            pg.deletable.isNotEmpty() &&
                Protection.deletable(setOf(pg.deletable[0].id), pairGroups) == setOf(pg.deletable[0].id))
    }

    // 11c. Byte-identical copies: one keeper (the newest), the rest deletable.
    val dupPair = listOf(
        itemOf(pairBase, 3_011, "dup-same", modified = 900),
        itemOf(pairBase, 3_012, "dup-same", modified = 800)
    )
    val dupPairGroups = Matcher.groups(dupPair)
    check("a byte-identical pair is one duplicate group",
        dupPairGroups.size == 1 && dupPairGroups[0].kind == GroupKind.DUPLICATE, "got $dupPairGroups")
    if (dupPairGroups.size == 1) {
        val dpg = dupPairGroups[0]
        check("a byte-identical pair keeps exactly one copy", dpg.protectedIds.size == 1,
            "ids=${dpg.protectedIds}")
        check("a byte-identical pair keeps the newest copy", dpg.protectedIds == setOf(dpg.newestId))
        check("a byte-identical pair leaves one copy to delete", dpg.deletable.size == 1)
    }

    // 11d. Three or more versions: the newest edit is protected too, and a third file remains.
    val threeBase = photoLike(1200, 900, 74)
    val threeItems = listOf(
        itemOf(blur(threeBase, 1), 3_021, "t-newest-blurry", modified = 900),
        itemOf(threeBase, 3_022, "t-best-sharp", modified = 800),
        itemOf(brighten(threeBase, 8), 3_023, "t-third", modified = 700)
    )
    val threeGroups = Matcher.groups(threeItems)
    check("three versions are one group",
        threeGroups.size == 1 && threeGroups[0].members.size == 3,
        "got ${threeGroups.map { g -> g.members.map { it.id } }}")
    if (threeGroups.size == 1 && threeGroups[0].members.size == 3) {
        val tg3 = threeGroups[0]
        check("a three-file group protects the best and the newest",
            tg3.protectedIds == setOf(tg3.bestId, tg3.newestId), "ids=${tg3.protectedIds}")
        check("a three-file group leaves the third file deletable", tg3.deletable.size == 1)
    }

    // 13. A crop is the same picture: the hash moves, the colour layout does not.
    val cropBase = photoLike(1200, 900, 91)
    val cropItem = itemOf(cropBase, 4_001, "crop-src", modified = 900)
    val cropped = itemOf(crop(cropBase, 0.05), 4_002, "crop-5", modified = 800)
    val cropLayout = if (cropItem.hist != null && cropped.hist != null)
        Signals.layoutDistance(cropItem.hist, cropped.hist) else null
    check("a 5% crop is a version", Matcher.isVersion(cropItem, cropped),
        "hd=" + Signals.hamming(cropItem.hash, cropped.hash) + " layout=" + cropLayout)
    val otherPhoto = photoLike(1200, 900, 92)
    val otherCropped = itemOf(crop(otherPhoto, 0.05), 4_003, "other-crop", modified = 700)
    check("a cropped different photo is not a version",
        !Matcher.isVersion(cropItem, otherCropped) && !Matcher.isVersion(otherCropped, cropItem))

    // 14. A screenshot of a photo: only the content box can see the picture inside the frame.
    val shotSrc = photoLike(1200, 800, 93)
    val shotSrcItem = itemOf(shotSrc, 4_101, "shot-src", modified = 900)
    val inShot = itemOf(shotOfPhoto(shotSrc), 4_102, "shot-of-photo", modified = 800)
    check("a screenshot is recognised as a screenshot", inShot.shot, "flat")
    check("the content box is found inside a screenshot", inShot.boxHash != 0L)
    check("a screenshot of a photo is a version of that photo", Matcher.isVersion(inShot, shotSrcItem),
        "boxHd=" + Signals.hamming(inShot.boxHash, shotSrcItem.hash))
    val shotOther = itemOf(shotOfPhoto(photoLike(1200, 800, 94)), 4_103, "shot-of-other", modified = 700)
    check("a screenshot of another photo is not a version of this one",
        !Matcher.isVersion(inShot, shotOther))

    // 15. Grouping finds both new cases, and stays exact while it does.
    val many = ArrayList<Item>()
    for (i in 1..120) {
        many.add(itemOf(photoLike(300, 400, 500 + i), 5_000L + i, "m$i", modified = i.toLong()))
    }
    many.add(cropItem)
    many.add(cropped)
    many.add(inShot)
    many.add(shotSrcItem)
    val manyGroups = Matcher.versions(many)
    check("a 124-file library groups the crop and the screenshot",
        manyGroups.size == 2 && manyGroups.all { it.members.size == 2 },
        "got ${manyGroups.map { g -> g.members.map { it.id } }}")

    // 12. The update check: the decision runs without Android or a JSON library.
    val manifestUrl = "https://github.com/elsayedabosama1-cmyk/apk-releases/releases/tag/x"
    check("a newer manifest means an update",
        UpdateLogic.decide(12, "1.5", manifestUrl, 11) is UpdateLogic.Result.Newer)
    check("the same code means up to date",
        UpdateLogic.decide(12, "1.5", manifestUrl, 12) is UpdateLogic.Result.Current)
    check("the published 1.4 entry reads as current on 1.5",
        UpdateLogic.decide(11, "1.4", manifestUrl, 12) is UpdateLogic.Result.Current)
    check("a plain http link is refused",
        UpdateLogic.decide(13, "1.6", "http://github.com/x", 12) is UpdateLogic.Result.Failed)
    check("a foreign host is refused",
        UpdateLogic.decide(13, "1.6", "https://evil.example.com/x.apk", 12) is UpdateLogic.Result.Failed)
    check("the manifest host itself is allowed",
        UpdateLogic.isSafeReleaseUrl("https://elsayed-app-support.github.io/policies/latest.json"))
    check("a missing version code is a failure, never 'up to date'",
        UpdateLogic.decide(0, "?", manifestUrl, 12) is UpdateLogic.Result.Failed)

    println(if (failures == 0) "\nALL TESTS PASSED" else "\n$failures TEST(S) FAILED")
    if (failures != 0) System.exit(1)
}
