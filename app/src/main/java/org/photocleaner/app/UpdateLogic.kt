package org.photocleaner.app

/**
 * The update check's decisions, with no Android or network code, so they can be unit tested.
 *
 * "You are on the latest version" is only ever returned when the manifest was read and compared.
 * Anything else, including a manifest with no entry for this app, comes back as [Result.Failed].
 */
object UpdateLogic {
    const val APP_KEY = "photo-cleaner"
    const val MAX_BYTES = 64 * 1024

    sealed interface Result {
        data class Newer(val version: String, val code: Int, val url: String) : Result
        data object Current : Result
        data class Failed(val reason: String) : Result
    }

    /** المالك والمستودع والوسم بتوعنا — اللينك المسموح لازم يكون جوّاهم، مش أي حتة على github.com. */
    private const val OWNER = "elsayedabosama1-cmyk"
    private const val REPO = "photo-cleaner"
    private const val RELEASE_TAG = "photo-cleaner-apk"

    /**
     * Only https links to this project's own release, or to the folder the published manifest
     * lives in, may be opened. A manifest edited to point anywhere else is refused outright.
     */
    fun isSafeReleaseUrl(url: String): Boolean {
        val u = try { java.net.URI(url) } catch (e: Exception) { return false }
        if (!u.scheme.equals("https", ignoreCase = true)) return false
        if (u.userInfo != null || u.port != -1) return false
        val host = u.host?.lowercase() ?: return false
        val path = u.path ?: return false
        if (path.contains("..") || path.contains("//") || path.contains('\\')) return false
        val lower = path.lowercase()
        if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c")) return false
        val tagBase = "/$OWNER/$REPO/releases/tag/$RELEASE_TAG"
        val downloadBase = "/$OWNER/$REPO/releases/download/$RELEASE_TAG/"
        return when (host) {
            "github.com" -> path == tagBase || path.startsWith("$tagBase/") || path.startsWith(downloadBase)
            "objects.githubusercontent.com", "raw.githubusercontent.com" -> path.startsWith("/$OWNER/$REPO/")
            "elsayedabosama1-cmyk.github.io", "elsayed-app-support.github.io" -> path.startsWith("/policies/")
            else -> false
        }
    }

    /**
     * The decision itself, from values a caller has already pulled out of the manifest, so it runs
     * in a plain JVM test with no Android and no JSON library. The reading of the JSON stays in
     * UpdateManifest.
     */
    fun decide(code: Int, version: String, url: String, installedCode: Int): Result {
        if (code <= 0) return Result.Failed("bad versionCode in manifest")
        if (code <= installedCode) return Result.Current
        val clean = url.trim()
        if (!isSafeReleaseUrl(clean)) return Result.Failed("release link rejected")
        return Result.Newer(version.trim().take(24), code, clean)
    }
}
