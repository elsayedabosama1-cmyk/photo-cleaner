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

    /** Only https links to the project's own GitHub pages may be opened. */
    fun isSafeReleaseUrl(url: String): Boolean {
        val u = try { java.net.URI(url) } catch (e: Exception) { return false }
        if (!u.scheme.equals("https", ignoreCase = true)) return false
        val host = u.host?.lowercase() ?: return false
        return host == "github.com" || host == "objects.githubusercontent.com" ||
            host == "raw.githubusercontent.com" || host == "elsayedabosama1-cmyk.github.io" ||
            host == "elsayed-app-support.github.io"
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
