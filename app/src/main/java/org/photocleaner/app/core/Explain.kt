package org.photocleaner.app.core

import java.security.MessageDigest

object FileHashing {
    fun sha256(bytes: ByteArray): String {
        val d = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(d.size * 2)
        for (b in d) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private val HEX = "0123456789abcdef".toCharArray()
}

/**
 * Why the app picked one member of a group. Pure string building so it is testable,
 * and so the wording stays identical everywhere it is shown.
 */
object Explain {

    private val NAMES = listOf("الحدّة", "الإضاءة", "الدقة", "نظافة الصورة")

    private fun parts(q: Quality) =
        listOf(q.sharpness, q.exposure, q.resolution, q.noise)

    /** Arabic sentence: which factors put [best] ahead of the rest of its group. */
    fun whyBest(group: Group): String {
        val best = group.members.firstOrNull { it.id == group.bestId } ?: return ""
        val bq = best.q ?: return ""
        val others = group.members.filter { it.id != best.id }.mapNotNull { it.q }
        if (others.isEmpty()) return "الصورة الوحيدة في المجموعة"
        val b = parts(bq)
        val wins = ArrayList<String>()
        for (i in 0 until 4) {
            val rivalMax = others.maxOf { parts(it)[i] }
            if (b[i] >= rivalMax - 0.001 && b[i] > rivalMax - 0.05) wins.add(NAMES[i])
        }
        val score = (bq.total * 100).toInt()
        return if (wins.isEmpty())
            "أعلى مجموع مركّب ($score٪) — مفيش عامل واحد حاسم"
        else "اختُيرت لأنها الأعلى في: ${wins.joinToString(" و ")} (درجة $score٪)"
    }

    /** Human readable difference between a version and the protected newest one. */
    fun versionNote(kind: GroupKind, isNewest: Boolean, isBest: Boolean): String = when {
        isNewest && isBest -> "آخر تعديل وأعلى جودة"
        isNewest -> "آخر تعديل — محمي من الحذف"
        isBest -> "أعلى جودة في المجموعة"
        kind == GroupKind.DUPLICATE -> "نسخة مطابقة بالبايت"
        else -> "نسخة أقدم"
    }
}
