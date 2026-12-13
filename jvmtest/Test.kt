import org.photocleaner.app.core.*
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

fun itemOf(p: Pixels, id: Long, fileHash: String?, modified: Long = 1_000L, takenAt: Long = 0L, quality: Double = 0.5): Item {
    val g = Signals.gray(p, QualityScorer.ANALYSIS, QualityScorer.ANALYSIS)
    val q = QualityScorer.score(g, QualityScorer.ANALYSIS, QualityScorer.ANALYSIS, p.w, p.h)
    return Item(
        id = id, w = p.w, h = p.h, hash = Signals.dHash(p), hist = Signals.histogram(p),
        lum = Signals.lumaHistogram(p), takenAt = takenAt, modified = modified,
        quality = q.total, size = 1000, fileHash = fileHash, q = q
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

    println(if (failures == 0) "\nALL TESTS PASSED" else "\n$failures TEST(S) FAILED")
    if (failures != 0) System.exit(1)
}
