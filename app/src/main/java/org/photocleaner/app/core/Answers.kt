package org.photocleaner.app.core

/** Everything the assistant is allowed to answer from. Filled from the local database. */
data class Snapshot(
    val images: Int = 0,
    val videos: Int = 0,
    val docs: Int = 0,
    val totalBytes: Long = 0,
    val dupGroups: Int = 0,
    val dupBytes: Long = 0,
    val verGroups: Int = 0,
    val verBytes: Long = 0,
    /** Bytes from byte-identical copies only: the part of the number nothing can go wrong in. */
    val savings: Long = 0,
    /** Bytes from similar-looking versions. Shown apart, never added to [savings]. */
    val suspectSavings: Long = 0,
    val trashCount: Int = 0,
    val trashBytes: Long = 0,
    val topFolders: List<Pair<String, Long>> = emptyList(),
    val biggest: List<Triple<String, Long, String>> = emptyList(), // name, bytes, kind
    val oldestName: String? = null,
    val oldestAt: Long = 0,
    val newestName: String? = null,
    val newestAt: Long = 0
)

/**
 * Answers about the user's own library, computed from the database.
 *
 * Deliberately not a language model: every number here comes straight from the scan, so an answer
 * can never be a plausible guess. The on-device model is only used for free-form talk.
 */
object Answers {

    private val DIACRITICS = Regex("[\\u064B-\\u0652\\u0670\\u06D6-\\u06ED]")

    fun normalize(text: String): String {
        var s = DIACRITICS.replace(text, "")
        s = s.replace('\u0623', '\u0627').replace('\u0625', '\u0627').replace('\u0622', '\u0627')
        s = s.replace('\u0649', '\u064A').replace('\u0629', '\u0647')
        s = s.replace("\u0640", "")
        return s.lowercase().trim()
    }

    fun size(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> "%.2f جيجا".format(bytes / (1024.0 * 1024 * 1024))
        bytes >= 1024L * 1024 -> "%.1f ميجا".format(bytes / (1024.0 * 1024))
        bytes >= 1024 -> "%.0f كيلو".format(bytes / 1024.0)
        else -> "$bytes بايت"
    }

    private fun has(q: String, vararg words: String) = words.any { q.contains(it) }

    /** Returns the answer, or null when the question is outside what the data can answer. */
    fun answer(question: String, s: Snapshot): String? {
        val q = normalize(question)
        if (q.isEmpty()) return null

        if (has(q, "اهلا", "السلام", "مرحبا", "هاي")) return "أهلًا. اسألني عن صورك وفيديوهاتك ومساحتك."

        if (has(q, "هوفر", "اوفر", "توفير", "اوفر كام", "هوفر كام", "ممكن اوفر")) {
            if (s.savings <= 0) return "مفيش مساحة مضمونة تتوفر دلوقتي: مفيش ملفات مكررة أو نسخ زيادة."
            return "تقدر توفر حوالي ${size(s.savings)} لو حذفت الملفات المحددة في المجموعات (من غير آخر تعديل ومن غير الأفضل جودة)."
        }
        if (has(q, "مكرر", "تكرار", "دوبليكيت")) {
            if (s.dupGroups == 0) return "مفيش ملفات مكررة (نفس البايتات بالظبط)."
            return "عندك ${s.dupGroups} مجموعة مكررة بالظبط، بحجم ${size(s.dupBytes)} إجمالًا."
        }
        if (has(q, "نسخ", "اصدار", "نسخه", "نسخة")) {
            if (s.verGroups == 0) return "مفيش مجموعات «نسخ من نفس الملف»."
            return "عندك ${s.verGroups} مجموعة نسخ (نفس اللقطة/الملف بإشارات متقاربة)، بحجم ${size(s.verBytes)}. الأحدث تعديلًا في كل مجموعة محمي ومش بيتحدد."
        }
        if (has(q, "سله", "السله", "محذوف", "مرجوع")) {
            if (s.trashCount == 0) return "سلة التطبيق فاضية."
            return "في السلة ${s.trashCount} ملف بحجم ${size(s.trashBytes)}. تقدر ترجعهم من تبويب «السلة»، وهتحقق من الهاش بعد الاسترجاع."
        }
        if (has(q, "اكبر مجلد", "اكبر فولدر", "المجلدات", "مجلد")) {
            if (s.topFolders.isEmpty()) return "لسه مفيش فحص. ابدأ فحص الصور الأول."
            val top = s.topFolders.take(3).joinToString("، ") { "${it.first}: ${size(it.second)}" }
            return "أكبر المجلدات: $top"
        }
        if (has(q, "اكبر ملف", "اكبر صور", "اتقل", "اكبر حجم", "اكبر")) {
            if (s.biggest.isEmpty()) return "لسه مفيش فحص."
            val top = s.biggest.take(3).joinToString("\n") { "• ${it.first} — ${size(it.second)}" }
            return "أكبر الملفات عندك:\n$top"
        }
        if (has(q, "اقدم", "قديم")) {
            if (s.oldestName == null) return "لسه مفيش فحص."
            return "أقدم ملف: ${s.oldestName} (${date(s.oldestAt)})."
        }
        if (has(q, "احدث", "جديد", "اخر")) {
            if (s.newestName == null) return "لسه مفيش فحص."
            return "آخر ملف اتعدّل: ${s.newestName} (${date(s.newestAt)})."
        }
        if (has(q, "مساحه", "حجم", "كام جيجا", "كام ميجا", "المساحه")) {
            if (s.totalBytes == 0L) return "لسه مفيش فحص."
            return "المفحوص ${size(s.totalBytes)}: صور ${s.images}، فيديو ${s.videos}، مستندات ${s.docs}. " +
                "المكرر ${size(s.dupBytes)} والنسخ ${size(s.verBytes)}، والمتوقع توفيره ${size(s.savings)}."
        }
        if (has(q, "صور", "صوره", "كم صوره", "كام صوره")) {
            return "عدد الصور المفحوصة: ${s.images}، بحجم ${size(s.totalBytes)} إجمالي المكتبة."
        }
        if (has(q, "فيديو", "فيديوهات", "مقاطع")) {
            if (s.videos == 0) return "مفيش فيديوهات مفحوصة لسه (المسح بيتطلب صلاحية الفيديو)."
            return "عندك ${s.videos} فيديو مفحوص."
        }
        if (has(q, "مستند", "مستندات", "pdf", "ملفات")) {
            if (s.docs == 0) return "مفيش مستندات مفحوصة. اختار مجلد من منتقي النظام عشان يتفحص."
            return "عندك ${s.docs} مستند مفحوص."
        }
        if (has(q, "ازاي", "طريقه", "اعمل ايه", "مساعده", "ساعدني")) {
            return "اسألني: هوفر كام؟ • فين المكرر؟ • أكبر مجلد؟ • أقدم ملف؟ • إيه في السلة؟ " +
                "وكمان تقدر تبدأ الفحص من «نظرة عامة»."
        }
        return null
    }

    fun suggestions(): List<String> = listOf(
        "هوفر كام؟",
        "عندي كام مكرر؟",
        "أكبر مجلد إيه؟",
        "أقدم ملف إمتى؟",
        "إيه اللي في السلة؟"
    )

    private fun date(ms: Long): String {
        if (ms <= 0) return "تاريخ غير معروف"
        val d = java.util.Calendar.getInstance().apply { timeInMillis = ms }
        val months = listOf(
            "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
            "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
        )
        return "${d.get(java.util.Calendar.DAY_OF_MONTH)} ${months[d.get(java.util.Calendar.MONTH)]} ${d.get(java.util.Calendar.YEAR)}"
    }
}
