package org.photocleaner.app

import org.json.JSONObject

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
            host == "raw.githubusercontent.com" || host == "elsayedabosama1-cmyk.github.io"
    }

    fun parseManifest(body: String, installedCode: Int): Result {
        if (body.isBlank()) return Result.Failed("empty response")
        if (body.length > MAX_BYTES) return Result.Failed("manifest too large")
        val root = try { JSONObject(body) } catch (e: Exception) { return Result.Failed("not JSON") }
        // The published manifest nests the apps under "apps"; a flat manifest is accepted too.
        val entry = root.optJSONObject("apps")?.optJSONObject(APP_KEY)
            ?: root.optJSONObject(APP_KEY)
            ?: return Result.Failed("no entry for this app")
        val code = entry.optInt("versionCode", 0)
        if (code <= 0) return Result.Failed("bad versionCode in manifest")
        if (code <= installedCode) return Result.Current
        val url = entry.optString("url", "").trim()
        if (!isSafeReleaseUrl(url)) return Result.Failed("release link rejected")
        return Result.Newer(entry.optString("version", "").take(24), code, url)
    }
}
