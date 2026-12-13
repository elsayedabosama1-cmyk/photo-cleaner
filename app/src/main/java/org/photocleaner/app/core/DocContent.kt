package org.photocleaner.app.core

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Document similarity decided by content, never by name.
 *
 * - Text documents (DOCX, TXT, MD, CSV, HTML, XML, JSON) are reduced to normalised text and
 *   compared by word-shingle overlap, so a re-saved copy with edits still matches.
 * - Everything else (PDF, scans, images) is compared by the picture of its first page.
 * - The file name is not part of any decision. Two different files that share a name must never
 *   land in one group.
 */
object DocContent {

    const val SIMILARITY_THRESHOLD = 0.80

    private val DIACRITICS = Regex("[\\u064B-\\u0652\\u0670\\u06D6-\\u06ED]")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}\\s]")

    fun normalizeText(raw: String): String {
        var s = DIACRITICS.replace(raw, "")
        s = NON_WORD.replace(s, " ")
        s = s.replace(Regex("\\s+"), " ")
        return s.trim().lowercase()
    }

    fun sha256(s: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }
    }

    /** Word shingles of 4, as a set. Small documents fall back to single words. */
    fun shingles(normalized: String): Set<String> {
        val words = normalized.split(' ').filter { it.isNotBlank() }
        if (words.size < 4) return words.toSet()
        val out = HashSet<String>(words.size)
        for (i in 0..words.size - 4) out.add(words.subList(i, i + 4).joinToString(" "))
        return out
    }

    /**
     * Overlap of the two documents' shingle sets, relative to the shorter one. Containment rather
     * than Jaccard, because a document that grew by a paragraph is still the same document.
     * Very short texts are refused: a handful of words proves nothing.
     */
    fun similarity(a: String, b: String): Double {
        val sa = shingles(normalizeText(a))
        val sb = shingles(normalizeText(b))
        if (sa.isEmpty() || sb.isEmpty()) return 0.0
        if (sa == sb) return 1.0
        val smaller = minOf(sa.size, sb.size)
        if (smaller < 8) return 0.0
        var inter = 0
        for (s in sa) if (s in sb) inter++
        return inter.toDouble() / smaller
    }

    /** Text of a .docx, pulled out of word/document.xml without any external library. */
    fun docxText(bytes: ByteArray): String? {
        val xml = try {
            var found: String? = null
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    if (e.name == "word/document.xml") {
                        found = zip.readBytes().toString(Charsets.UTF_8)
                        break
                    }
                    e = zip.nextEntry
                }
            }
            found
        } catch (ex: Exception) {
            null
        } ?: return null
        return xml.replace(Regex("</w:p>"), "\n")
            .replace(Regex("<w:tab[^>]*/>"), " ")
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'")
    }

    fun isTextLike(extension: String): Boolean =
        extension.lowercase() in setOf("txt", "md", "csv", "json", "xml", "html", "htm", "log", "srt")

    fun extensionOf(name: String): String =
        name.substringAfterLast('.', "").lowercase()
}
